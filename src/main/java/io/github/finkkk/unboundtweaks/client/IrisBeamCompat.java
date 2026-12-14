package io.github.finkkk.unboundtweaks.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.logging.LogUtils;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import me.moltea.unbound.api.client.ModGraphics;
import me.moltea.unbound.client.RenderCompat;
import me.moltea.unbound.mc.render.Draw;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.slf4j.Logger;

/**
 * 光影管线下 Unbound 光柱/光晕/射线/力场等“不写深度”半透明特效的延后渲染适配。
 * <p>
 * 根因：Unbound 的 {@code OrbitalHeartRenderer}（方块实体阶段）与 {@code MomentBeams}（{@code AFTER_ENTITIES}）
 * 都会在 {@code LevelRenderer.renderLevel} 实体阶段结束前通过 {@code bufferSource.endBatch()} 刷出几何体，
 * 这早于 Iris 的 {@code beginTranslucents()}（{@code deferred} 阶段）。
 * 光柱内核（{@code BODY}）写入深度，但外层光晕/流光/光环/角柱光球（{@code GLOW}/{@code OVER}/{@code SHADE}）
 * 仅做深度测试（{@code DepthMode.TEST}）而不写深度，且在光影下回退到 {@code gbuffers_spidereyes}：
 * <ul>
 *   <li>在 Solas、BSL 等延迟光影下，背景为天空的像素深度仍为 {@code 1.0}，{@code deferred} 天空渲染会将其整片覆写，
 *       导致光晕只在背景有山体/方块处可见、在山脊线与地平线处被“刀切”消失；</li>
 *   <li>在 Photon 等设置 {@code blend.gbuffers_spidereyes = off} 并写入 G-Buffer 的光影下，加法光晕还会退化成硬边实心块。</li>
 * </ul>
 * 本类在启用光影包且位于主世界渲染阶段（非阴影通道）时，将上述不写深度的光效批次就地录入独立的顶点缓冲，
 * 延后到 Iris {@code final} 结束后的后置阶段（与 {@code unbound$overWorld} 同一时机）使用 Unbound 原生
 * {@code entity_glow} 核心着色器叠加到主渲染目标，并复用主深度缓冲（含 TAAU 深度拉伸）保持精确前景遮挡。
 */
public final class IrisBeamCompat {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int INITIAL_BUFFER_BYTES = 4096;
    private static final int IDLE_FRAME_LIMIT = 600;

    /**
     * Unbound 所有在实体/方块实体/AFTER_ENTITIES 阶段提交、且仅做深度测试（{@code DepthMode.TEST}）的
     * 光柱、光晕、能量射线与力场 {@link RenderType} 名称白名单。
     */
    private static final Set<String> DEFERRED_RENDER_TYPES = Set.of(
            "unbound_beam_glow",
            "unbound_beam_over",
            "unbound_beam_shade",
            "unbound_ray_glow",
            "unbound_ray_flow",
            "unbound_ray_over",
            "unbound_field_glow",
            "unbound_field_tint"
    );

    private static final Map<RenderType, PendingBatch> BATCHES = new LinkedHashMap<>();
    private static final Matrix4f CAPTURED_MODEL_VIEW = new Matrix4f();
    private static final Matrix4f CAPTURED_PROJECTION = new Matrix4f();

    private static boolean inLevelRender;
    private static boolean inBeamPass;
    private static boolean hasPendingVertices;
    private static boolean loggedError;
    private static float capturedFogStart = Float.MAX_VALUE;
    private static float capturedFogEnd = Float.MAX_VALUE;
    private static FogShape capturedFogShape = FogShape.SPHERE;

    private IrisBeamCompat() {}

    static void install() {
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ignored) -> releaseAll());
    }

    /** 在 {@code LevelRenderer.renderLevel} 调用前开启本帧捕获窗口。 */
    public static void beginLevelRender() {
        inLevelRender = true;
        discardPendingBuilders();
        hasPendingVertices = false;
    }

    /** 在 {@code LevelRenderer.renderLevel} 返回后关闭捕获窗口。 */
    public static void endLevelRender() {
        inLevelRender = false;
    }

    /** 当前是否正处于后置光柱光晕绘制阶段（供 {@code UnboundPipelineMixin} 选用原生 {@code entity_glow} 着色器）。 */
    public static boolean inBeamPass() {
        return inBeamPass;
    }

    /**
     * 尝试拦截并延后 {@link Draw#custom(PoseStack, RenderType, Draw.Geometry)} 调用。
     *
     * @return {@code true} 表示顶点已录入延后批次，调用方应跳过本次即时提交。
     */
    public static boolean tryDefer(PoseStack poseStack, RenderType type, Draw.Geometry geometry) {
        if (!inLevelRender || inBeamPass || poseStack == null || type == null || geometry == null) {
            return false;
        }
        if (!ClientTweaksConfig.options().irisBeamGlowCompat()
                || !ModGraphics.shaderPack()
                || RenderCompat.shadowPass()) {
            return false;
        }
        if (!isDeferredRenderType(type)) {
            return false;
        }
        try {
            if (!hasPendingVertices) {
                CAPTURED_MODEL_VIEW.set(RenderSystem.getModelViewMatrix());
                CAPTURED_PROJECTION.set(RenderSystem.getProjectionMatrix());
                capturedFogStart = RenderSystem.getShaderFogStart();
                capturedFogEnd = RenderSystem.getShaderFogEnd();
                capturedFogShape = RenderSystem.getShaderFogShape();
                hasPendingVertices = true;
            }
            PendingBatch batch = BATCHES.computeIfAbsent(type, ignored -> new PendingBatch());
            batch.usedThisFrame = true;
            batch.idleFrames = 0;
            if (batch.builder == null) {
                batch.builder = new BufferBuilder(batch.allocator, type.mode(), type.format());
            }
            geometry.render(poseStack.last(), batch.builder);
            return true;
        } catch (RuntimeException exception) {
            if (!loggedError) {
                loggedError = true;
                LOGGER.warn("Failed to defer Unbound beam glow draw; falling back to immediate rendering", exception);
            }
            discardPendingBuilders();
            hasPendingVertices = false;
            return false;
        }
    }

    /**
     * 在 Iris 世界渲染管线结束后的后置阶段统一绘制所有延后的光柱/光晕批次。
     */
    public static void flushOverWorld(RenderTarget mainTarget) {
        if (!hasPendingVertices) {
            pruneIdleBatches();
            return;
        }
        hasPendingVertices = false;
        if (!ClientTweaksConfig.options().irisBeamGlowCompat()
                || !ModGraphics.shaderPack()
                || mainTarget == null) {
            discardPendingBuilders();
            pruneIdleBatches();
            return;
        }

        IrisSkyCompat.prepareOverWorldSurface(mainTarget);

        Matrix4f prevProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        VertexSorting prevSorting = RenderSystem.getVertexSorting();
        float prevFogStart = RenderSystem.getShaderFogStart();
        float prevFogEnd = RenderSystem.getShaderFogEnd();
        FogShape prevFogShape = RenderSystem.getShaderFogShape();
        float[] currentColor = RenderSystem.getShaderColor();
        float prevR = currentColor[0];
        float prevG = currentColor[1];
        float prevB = currentColor[2];
        float prevA = currentColor[3];

        Matrix4fStack modelViewStack = RenderSystem.getModelViewStack();
        modelViewStack.pushMatrix();
        inBeamPass = true;
        try {
            mainTarget.bindWrite(true);
            RenderSystem.setProjectionMatrix(CAPTURED_PROJECTION, VertexSorting.DISTANCE_TO_ORIGIN);
            modelViewStack.set(CAPTURED_MODEL_VIEW);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setShaderFogStart(capturedFogStart);
            RenderSystem.setShaderFogEnd(capturedFogEnd);
            RenderSystem.setShaderFogShape(capturedFogShape);
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);

            for (Map.Entry<RenderType, PendingBatch> entry : BATCHES.entrySet()) {
                PendingBatch batch = entry.getValue();
                BufferBuilder builder = batch.builder;
                if (builder == null) {
                    continue;
                }
                batch.builder = null;
                MeshData mesh = builder.build();
                if (mesh != null) {
                    try (mesh) {
                        entry.getKey().draw(mesh);
                    }
                    batch.allocator.clear();
                } else {
                    batch.allocator.discard();
                }
            }
        } catch (RuntimeException exception) {
            if (!loggedError) {
                loggedError = true;
                LOGGER.warn("Error while flushing deferred Unbound beam glow pass", exception);
            }
            discardPendingBuilders();
        } finally {
            inBeamPass = false;
            modelViewStack.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(prevProjection, prevSorting);
            RenderSystem.setShaderFogStart(prevFogStart);
            RenderSystem.setShaderFogEnd(prevFogEnd);
            RenderSystem.setShaderFogShape(prevFogShape);
            RenderSystem.setShaderColor(prevR, prevG, prevB, prevA);
            mainTarget.bindWrite(true);
            pruneIdleBatches();
        }
    }

    /** 帧结束兜底清理：若因异常跳过了后置刷出或已退出世界，确保状态复位与离堆缓冲释放。 */
    public static void endFrame() {
        inLevelRender = false;
        inBeamPass = false;
        if (hasPendingVertices) {
            discardPendingBuilders();
            hasPendingVertices = false;
        }
        if (Minecraft.getInstance().level == null && !BATCHES.isEmpty()) {
            closeAllBatches();
        }
    }

    /** 退出世界时立即释放所有延后批次的离堆缓冲。 */
    static void releaseAll() {
        inLevelRender = false;
        inBeamPass = false;
        hasPendingVertices = false;
        closeAllBatches();
    }

    static boolean isDeferredRenderType(RenderType type) {
        return DEFERRED_RENDER_TYPES.contains(type.toString());
    }

    private static void discardPendingBuilders() {
        for (PendingBatch batch : BATCHES.values()) {
            if (batch.builder != null) {
                batch.builder = null;
                batch.allocator.discard();
            }
        }
    }

    private static void pruneIdleBatches() {
        if (BATCHES.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<RenderType, PendingBatch>> it = BATCHES.entrySet().iterator();
        while (it.hasNext()) {
            PendingBatch batch = it.next().getValue();
            if (batch.usedThisFrame) {
                batch.usedThisFrame = false;
                batch.idleFrames = 0;
            } else if (++batch.idleFrames >= IDLE_FRAME_LIMIT) {
                batch.allocator.close();
                it.remove();
            }
        }
    }

    private static void closeAllBatches() {
        for (PendingBatch batch : BATCHES.values()) {
            batch.builder = null;
            batch.allocator.close();
        }
        BATCHES.clear();
    }

    private static final class PendingBatch {
        final ByteBufferBuilder allocator = new ByteBufferBuilder(INITIAL_BUFFER_BYTES);
        BufferBuilder builder;
        boolean usedThisFrame;
        int idleFrames;
    }
}
