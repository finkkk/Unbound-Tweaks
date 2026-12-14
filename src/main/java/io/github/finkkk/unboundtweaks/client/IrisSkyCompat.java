package io.github.finkkk.unboundtweaks.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Optional;
import me.moltea.unbound.api.client.ModGraphics;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;

/**
 * Unbound 后置天空/望远镜渲染与 Iris 光影管线（特别是 Photon 等使用逐缓冲混合与 TAAU 的光影）的兼容修复。
 * <p>
 * 解决三类根因问题：
 * <ol>
 *   <li><b>Iris 逐缓冲混合状态泄漏</b>：Photon 在 {@code shaders.properties} 中使用
 *       {@code blend.<program>.colortex0 = ONE ONE_MINUS_SRC_ALPHA ...}，Iris 1.8.x 的
 *       {@code IrisRenderSystem.blendFuncSeparatei} 修改了 GPU Draw Buffer 0 的混合函数但未使
 *       {@link GlStateManager} 的 Java 混合函数缓存失效，导致后续 {@code SRC_ALPHA} 混合被缓存短路跳过，
 *       非预乘星云贴图以 {@code GL_ONE} 全亮度叠加成实心过曝像素块。</li>
 *   <li><b>TAAU 缩放深度缓冲错位</b>：开启 TAAU（如 {@code TAAU_RENDER_SCALE=0.70}）时，光影仅在深度缓冲左下角
 *       {@code scale × scale} 区域渲染了世界深度，{@code final} 阶段仅放大了彩色画面而未放大主目标深度缓冲。
 *       Unbound 在后置阶段按全屏分辨率与主深度做深度测试时，右侧与上方区域深度恒为 1.0 导致星云覆盖地面，
 *       且左下角山脉轮廓错位缩小。通过一次 GPU {@code glBlitFramebuffer} 将有效深度子区域拉伸至全屏即可完全对齐。</li>
 *   <li><b>后置阶段柔边被 0.1 阈值切硬</b>：Unbound 的 {@code Pipeline.texColor()} 在光影开启时回退到原版
 *       {@code position_tex_color}（丢弃 {@code alpha < 0.1}），而 {@code unbound$overWorld} 运行在 Iris 世界管线
 *       结束之后，可安全使用 Unbound 自己的 {@code sky_tex_color}（仅丢弃 {@code alpha == 0.0}）保留完整柔边。</li>
 * </ol>
 */
public final class IrisSkyCompat {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final float MIN_VALID_SCALE = 0.10F;
    private static final float MAX_SCALED_THRESHOLD = 0.999F;

    private static boolean inOverWorldPass;
    private static boolean surfacePreparedThisFrame;

    // Iris 选项反射缓存（无 Iris 编译期依赖；仅在光影包切换或选项变更计数变化时重新读取）。
    private static boolean irisProbeInit;
    private static boolean irisReflectBroken;
    private static Method irisGetCurrentPack;
    private static Method packGetShaderPackOptions;
    private static Method optionsGetOptionSet;
    private static Method optionsGetOptionValues;
    private static Method optionSetGetBooleanOptions;
    private static Method optionSetGetStringOptions;
    private static Method valuesGetBooleanOrDefault;
    private static Method valuesGetStringOrDefault;
    private static Method valuesGetOptionsChanged;
    private static Object cachedPack;
    private static int cachedOptionsChanged = Integer.MIN_VALUE;
    private static float cachedTaauScale = 1.0F;

    // 复用的临时深度缓冲（仅在 TAAU 激活时按需分配，大小仅等于缩放后的有效区域）。
    private static int tempFbo = -1;
    private static int tempDepthTex = -1;
    private static int tempWidth = -1;
    private static int tempHeight = -1;
    private static int tempFormat = -1;
    private static boolean depthBlitFailed;

    private IrisSkyCompat() {}

    /**
     * 在 Unbound 的 {@code GameRendererMixin#unbound$overWorld} 之前调用。
     */
    public static void beginOverWorldPass(RenderTarget mainTarget) {
        surfacePreparedThisFrame = false;
        var options = ClientTweaksConfig.options();
        if (!ModGraphics.shaderPack()) {
            inOverWorldPass = false;
            releaseTempDepth();
            return;
        }
        if (!options.irisShaderCompat()) {
            inOverWorldPass = false;
            if (!options.irisBeamGlowCompat()) {
                releaseTempDepth();
            }
            return;
        }
        inOverWorldPass = true;
        prepareOverWorldSurface(mainTarget);
    }

    /**
     * 供 {@link IrisSkyCompat} 与 {@link IrisBeamCompat} 共用的后置表面准备逻辑：
     * 每帧仅执行一次混合状态同步与 TAAU 深度拉伸，避免重复 blit 深度缓冲。
     */
    static void prepareOverWorldSurface(RenderTarget mainTarget) {
        if (surfacePreparedThisFrame) {
            return;
        }
        surfacePreparedThisFrame = true;
        syncBlendState();
        float scale = resolveTaauScale();
        if (scale < MAX_SCALED_THRESHOLD && mainTarget != null) {
            upscaleDepthForOverWorld(mainTarget, scale);
        } else {
            releaseTempDepth();
        }
    }

    /**
     * 在 Unbound 的 {@code GameRendererMixin#unbound$overWorld} 之后或 {@code renderLevel} 返回时调用。
     */
    public static void endOverWorldPass() {
        inOverWorldPass = false;
        surfacePreparedThisFrame = false;
    }

    public static boolean inOverWorldPass() {
        return inOverWorldPass;
    }

    /**
     * 强制通过非索引 {@code glBlendFuncSeparate} 覆盖所有 Draw Buffer 的混合函数，
     * 清除 Iris 逐缓冲混合（{@code glBlendFuncSeparateiARB}）造成的 GPU 状态与 {@link GlStateManager} 缓存脱节。
     */
    private static void syncBlendState() {
        // 先切到非常规组合再切回默认组合，确保绕过 GlStateManager 的相同参数短路缓存并真正发出原生 GL 调用。
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE
        );
        RenderSystem.defaultBlendFunc();
    }

    /**
     * 将主渲染目标深度缓冲左下角 {@code [0, 0, srcW, srcH]} 的 TAAU 有效世界深度拉伸 blit 到全屏 {@code [0, 0, fullW, fullH]}。
     */
    private static void upscaleDepthForOverWorld(RenderTarget mainTarget, float scale) {
        if (depthBlitFailed || !mainTarget.useDepth) {
            return;
        }
        int mainFbo = mainTarget.frameBufferId;
        int depthTex = mainTarget.getDepthTextureId();
        if (mainFbo <= 0 || depthTex <= 0) {
            return;
        }

        int prevTex2D = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int fullWidth;
        int fullHeight;
        int internalFormat;
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthTex);
            fullWidth = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
            fullHeight = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
            internalFormat = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex2D);
        }
        if (fullWidth <= 1 || fullHeight <= 1 || internalFormat <= 0) {
            return;
        }

        int srcWidth = Math.clamp(Math.round(fullWidth * scale), 1, fullWidth);
        int srcHeight = Math.clamp(Math.round(fullHeight * scale), 1, fullHeight);
        if (srcWidth >= fullWidth && srcHeight >= fullHeight) {
            return;
        }

        int prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        boolean scissorEnabled = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        try {
            if (!ensureTempDepth(srcWidth, srcHeight, internalFormat)) {
                return;
            }
            // glBlitFramebuffer 受 Scissor Test 影响，必须临时关闭以保证全屏深度完整写入。
            if (scissorEnabled) {
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
            }
            // 第一步：1:1 备份左下角有效深度到临时 FBO，避免同 FBO 自拷贝的未定义行为。
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, mainFbo);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, tempFbo);
            GL30.glBlitFramebuffer(
                    0, 0, srcWidth, srcHeight,
                    0, 0, srcWidth, srcHeight,
                    GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST
            );
            // 第二步：从临时 FBO 将有效深度拉伸放大回主目标全屏深度缓冲。
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, tempFbo);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, mainFbo);
            GL30.glBlitFramebuffer(
                    0, 0, srcWidth, srcHeight,
                    0, 0, fullWidth, fullHeight,
                    GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST
            );
        } catch (RuntimeException exception) {
            depthBlitFailed = true;
            releaseTempDepth();
            LOGGER.warn("Disabled Unbound Tweaks TAAU depth upscale due to OpenGL error", exception);
        } finally {
            if (scissorEnabled) {
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
            mainTarget.bindWrite(true);
        }
    }

    private static boolean ensureTempDepth(int width, int height, int internalFormat) {
        if (tempFbo > 0 && tempDepthTex > 0
                && tempWidth == width && tempHeight == height && tempFormat == internalFormat) {
            return true;
        }
        releaseTempDepth();

        int prevTex2D = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevFbo = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        int tex = GL11.glGenTextures();
        int fbo = GL30.glGenFramebuffers();
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);

            int pixelFormat;
            int pixelType;
            int attachment;
            if (internalFormat == GL30.GL_DEPTH24_STENCIL8) {
                pixelFormat = GL30.GL_DEPTH_STENCIL;
                pixelType = GL30.GL_UNSIGNED_INT_24_8;
                attachment = GL30.GL_DEPTH_STENCIL_ATTACHMENT;
            } else if (internalFormat == GL30.GL_DEPTH32F_STENCIL8) {
                pixelFormat = GL30.GL_DEPTH_STENCIL;
                pixelType = GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV;
                attachment = GL30.GL_DEPTH_STENCIL_ATTACHMENT;
            } else if (internalFormat == GL30.GL_DEPTH_COMPONENT32F) {
                pixelFormat = GL11.GL_DEPTH_COMPONENT;
                pixelType = GL11.GL_FLOAT;
                attachment = GL30.GL_DEPTH_ATTACHMENT;
            } else {
                // 覆盖 GL_DEPTH_COMPONENT / GL_DEPTH_COMPONENT16 / GL_DEPTH_COMPONENT24 / GL_DEPTH_COMPONENT32。
                pixelFormat = GL11.GL_DEPTH_COMPONENT;
                pixelType = GL11.GL_UNSIGNED_INT;
                attachment = GL30.GL_DEPTH_ATTACHMENT;
            }

            int allocFormat = internalFormat == GL11.GL_DEPTH_COMPONENT
                    ? GL14.GL_DEPTH_COMPONENT24
                    : internalFormat;
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, allocFormat, width, height, 0,
                    pixelFormat, pixelType, (ByteBuffer) null);

            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, tex, 0);
            GL11.glDrawBuffer(GL11.GL_NONE);
            GL11.glReadBuffer(GL11.GL_NONE);

            int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                GL30.glDeleteFramebuffers(fbo);
                GL11.glDeleteTextures(tex);
                depthBlitFailed = true;
                LOGGER.warn("Could not initialize TAAU depth upscale framebuffer (status=0x{}, format=0x{})",
                        Integer.toHexString(status), Integer.toHexString(internalFormat));
                return false;
            }
            tempFbo = fbo;
            tempDepthTex = tex;
            tempWidth = width;
            tempHeight = height;
            tempFormat = internalFormat;
            return true;
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex2D);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);
        }
    }

    private static void releaseTempDepth() {
        if (tempFbo > 0) {
            GL30.glDeleteFramebuffers(tempFbo);
            tempFbo = -1;
        }
        if (tempDepthTex > 0) {
            GL11.glDeleteTextures(tempDepthTex);
            tempDepthTex = -1;
        }
        tempWidth = -1;
        tempHeight = -1;
        tempFormat = -1;
    }

    /**
     * 通过反射读取当前 Iris 光影包的 TAAU 渲染缩放比例（未启用或不支持时返回 {@code 1.0F}）。
     */
    private static float resolveTaauScale() {
        if (!initIrisReflection()) {
            return 1.0F;
        }
        try {
            Object optionalPack = irisGetCurrentPack.invoke(null);
            if (!(optionalPack instanceof Optional<?> opt) || opt.isEmpty()) {
                cachedPack = null;
                cachedTaauScale = 1.0F;
                return 1.0F;
            }
            Object pack = opt.get();
            Object packOptions = packGetShaderPackOptions.invoke(pack);
            Object optionValues = optionsGetOptionValues.invoke(packOptions);
            int optionsChanged = (Integer) valuesGetOptionsChanged.invoke(optionValues);
            if (pack == cachedPack && optionsChanged == cachedOptionsChanged) {
                return cachedTaauScale;
            }

            float computed = 1.0F;
            Object optionSet = optionsGetOptionSet.invoke(packOptions);
            Map<?, ?> boolOptions = (Map<?, ?>) optionSetGetBooleanOptions.invoke(optionSet);
            Map<?, ?> stringOptions = (Map<?, ?>) optionSetGetStringOptions.invoke(optionSet);
            if (boolOptions.containsKey("TAAU") && stringOptions.containsKey("TAAU_RENDER_SCALE")) {
                boolean taaEnabled = !boolOptions.containsKey("TAA")
                        || Boolean.TRUE.equals(valuesGetBooleanOrDefault.invoke(optionValues, "TAA"));
                boolean taauEnabled = Boolean.TRUE.equals(valuesGetBooleanOrDefault.invoke(optionValues, "TAAU"));
                if (taaEnabled && taauEnabled) {
                    Object rawScale = valuesGetStringOrDefault.invoke(optionValues, "TAAU_RENDER_SCALE");
                    computed = parseTaauScale(rawScale instanceof String text ? text : null);
                }
            }
            cachedPack = pack;
            cachedOptionsChanged = optionsChanged;
            cachedTaauScale = computed;
            return computed;
        } catch (ReflectiveOperationException | RuntimeException exception) {
            irisReflectBroken = true;
            cachedPack = null;
            cachedTaauScale = 1.0F;
            LOGGER.warn("Could not read Iris shaderpack TAAU options; falling back to 1.0 scale", exception);
            return 1.0F;
        }
    }

    private static boolean initIrisReflection() {
        if (irisProbeInit) {
            return !irisReflectBroken;
        }
        irisProbeInit = true;
        try {
            Class<?> irisClass = Class.forName("net.irisshaders.iris.Iris");
            Class<?> packClass = Class.forName("net.irisshaders.iris.shaderpack.ShaderPack");
            Class<?> packOptionsClass = Class.forName("net.irisshaders.iris.shaderpack.option.ShaderPackOptions");
            Class<?> optionSetClass = Class.forName("net.irisshaders.iris.shaderpack.option.OptionSet");
            Class<?> optionValuesClass = Class.forName("net.irisshaders.iris.shaderpack.option.values.OptionValues");

            irisGetCurrentPack = irisClass.getMethod("getCurrentPack");
            packGetShaderPackOptions = packClass.getMethod("getShaderPackOptions");
            optionsGetOptionSet = packOptionsClass.getMethod("getOptionSet");
            optionsGetOptionValues = packOptionsClass.getMethod("getOptionValues");
            optionSetGetBooleanOptions = optionSetClass.getMethod("getBooleanOptions");
            optionSetGetStringOptions = optionSetClass.getMethod("getStringOptions");
            valuesGetBooleanOrDefault = optionValuesClass.getMethod("getBooleanValueOrDefault", String.class);
            valuesGetStringOrDefault = optionValuesClass.getMethod("getStringValueOrDefault", String.class);
            valuesGetOptionsChanged = optionValuesClass.getMethod("getOptionsChanged");
            return true;
        } catch (ClassNotFoundException ignored) {
            // 未安装 Iris 或使用其他光影加载器时静默降级，仅执行与 Iris 无关的混合状态刷新。
            irisReflectBroken = true;
            return false;
        } catch (ReflectiveOperationException exception) {
            irisReflectBroken = true;
            LOGGER.warn("Iris shader option reflection unavailable", exception);
            return false;
        }
    }

    /** 解析并校验 TAAU 缩放系数；非法或不需要缩放时返回 {@code 1.0F}。 */
    public static float parseTaauScale(String raw) {
        if (raw == null) {
            return 1.0F;
        }
        try {
            float value = Float.parseFloat(raw.strip());
            if (!Float.isFinite(value) || value < MIN_VALID_SCALE || value >= MAX_SCALED_THRESHOLD) {
                return 1.0F;
            }
            return value;
        } catch (NumberFormatException ignored) {
            return 1.0F;
        }
    }
}
