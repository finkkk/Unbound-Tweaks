package io.github.finkkk.unboundtweaks.client;

import com.mojang.brigadier.arguments.BoolArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;

/**
 * 客户端功能开关配置（{@code unboundtweaks-client.toml}）。
 * <p>
 * 与服务端配置一样，通过不可变 {@link Options} 快照和 {@code volatile} 发布，确保每帧渲染热路径
 * 无锁读取且在配置加载/重载时即时生效。
 */
public final class ClientTweaksConfig {
    public static final int DEFAULT_DISTANT_EMITTER_BEAM_RANGE = 4000;
    public static final int MAX_DISTANT_EMITTER_BEAM_RANGE = 4000;

    private static final ModConfigSpec SPEC;
    private static final ModConfigSpec.BooleanValue IRIS_SHADER_COMPAT;
    private static final ModConfigSpec.BooleanValue IRIS_BEAM_GLOW_COMPAT;
    private static final ModConfigSpec.BooleanValue PRESERVE_FULL_BRIGHT_LIGHTMAP;
    private static final ModConfigSpec.BooleanValue FIX_OFF_SCREEN_BLOCK_ENTITY_CULLING;
    private static final ModConfigSpec.BooleanValue DISTANT_EMITTER_BEAM;
    private static final ModConfigSpec.IntValue DISTANT_EMITTER_BEAM_RANGE;
    private static final ModConfigSpec.BooleanValue IMBLOCKER_UNBOUND_COMPAT;
    private static final ModConfigSpec.BooleanValue FIX_SABLE_SUBLEVEL_RENDERING;
    private static final ModConfigSpec.BooleanValue VIVECRAFT_TELESCOPE_COMPAT;
    private static final ModConfigSpec.BooleanValue RENDER_SPACESUITS;
    private static final Options DEFAULT = new Options(
            true, true, true, true, true, DEFAULT_DISTANT_EMITTER_BEAM_RANGE, true, true, true, false);
    private static volatile Options active = DEFAULT;
    private static volatile int revision;

    static {
        var builder = new ModConfigSpec.Builder();
        IRIS_SHADER_COMPAT = builder.comment("【光影与视觉兼容】",
                        "修复 Iris 光影下 Unbound 望远镜星空和陨石光效的混合、深度及边缘问题。")
                .translation("unboundtweaks.configuration.irisShaderCompat")
                .define("irisShaderCompat", true);
        IRIS_BEAM_GLOW_COMPAT = builder.comment("启用光影时，延后绘制 Unbound 光柱、光环、光线和力场的外层光晕，避免被延迟天空渲染覆盖。")
                .translation("unboundtweaks.configuration.irisBeamGlowCompat")
                .define("irisBeamGlowCompat", true);
        PRESERVE_FULL_BRIGHT_LIGHTMAP = builder.comment("保留光照贴图的全亮像素，避免界面文字和物品图标随天气、时间或世界事件变暗或偏色。")
                .translation("unboundtweaks.configuration.preserveFullBrightLightmap")
                .define("preserveFullBrightLightmap", true);
        FIX_OFF_SCREEN_BLOCK_ENTITY_CULLING = builder.comment("防止空间站背景飞船、星门和轨道发射台等模型因核心方块离开视野而闪烁或消失。")
                .translation("unboundtweaks.configuration.fixOffScreenBlockEntityCulling")
                .define("fixOffScreenBlockEntityCulling", true);
        DISTANT_EMITTER_BEAM = builder.comment("【发射台远景】",
                        "在区块视距外显示空间站发射台的远景光柱。")
                .translation("unboundtweaks.configuration.distantEmitterBeam")
                .define("distantEmitterBeam", true);
        DISTANT_EMITTER_BEAM_RANGE = builder.comment("远景光柱的最大水平渲染距离，单位为格。0 跟随客户端视距，默认 4000。")
                .translation("unboundtweaks.configuration.distantEmitterBeamRange")
                .defineInRange("distantEmitterBeamRange", DEFAULT_DISTANT_EMITTER_BEAM_RANGE, 0, MAX_DISTANT_EMITTER_BEAM_RANGE);
        IMBLOCKER_UNBOUND_COMPAT = builder.comment("【其他模组联动】",
                        "检测到 IMBlocker 时，将 Unbound 自绘输入框加入白名单，支持中文输入法。")
                .translation("unboundtweaks.configuration.imBlockerUnboundCompat")
                .define("imBlockerUnboundCompat", true);
        FIX_SABLE_SUBLEVEL_RENDERING = builder.comment("检测到 Sable 时，修复物理结构中的 Unbound 机器被主世界渲染裁剪隐藏的问题。")
                .translation("unboundtweaks.configuration.fixSableSubLevelRendering")
                .define("fixSableSubLevelRendering", true);
        VIVECRAFT_TELESCOPE_COMPAT = builder.comment("在 Vivecraft 的 VR 模式中，用头显转向操控 Unbound 望远镜。默认开启。")
                .translation("unboundtweaks.configuration.vivecraftTelescopeCompat")
                .define("vivecraftTelescopeCompat", true);
        RENDER_SPACESUITS = builder.comment("显示所有玩家穿戴的 Unbound 宇航服。默认关闭，适用于 PC 和 VR。",
                        "开启后，Vivecraft 的 VR 模式仍会隐藏自己的宇航服。也可用 /spacesuitrender true 或 false 修改。")
                .translation("unboundtweaks.configuration.renderSpacesuits")
                .define("renderSpacesuits", false);
        SPEC = builder.build();
    }

    private ClientTweaksConfig() {}

    static void register(ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, SPEC, "unboundtweaks-client.toml");
        NeoForge.EVENT_BUS.addListener(ClientTweaksConfig::onRegisterClientCommands);
        var modBus = container.getEventBus();
        if (modBus != null) {
            modBus.addListener(ClientTweaksConfig::onLoaded);
            modBus.addListener(ClientTweaksConfig::onReloaded);
            modBus.addListener(ClientTweaksConfig::onUnloaded);
        }
    }

    public static Options options() {
        return active;
    }

    public static int revision() {
        return revision;
    }

    private static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("spacesuitrender")
                .executes(context -> reportSpacesuitRendering(context.getSource()))
                .then(Commands.argument("enabled", BoolArgumentType.bool())
                        .executes(context -> {
                            RENDER_SPACESUITS.set(BoolArgumentType.getBool(context, "enabled"));
                            SPEC.save();
                            refreshLoaded();
                            return reportSpacesuitRendering(context.getSource());
                        })));
    }

    private static int reportSpacesuitRendering(CommandSourceStack source) {
        boolean enabled = options().renderSpacesuits();
        source.sendSuccess(() -> Component.translatable(enabled
                ? "unboundtweaks.spacesuit_render.enabled"
                : "unboundtweaks.spacesuit_render.disabled"), false);
        return 1;
    }

    private static void onLoaded(ModConfigEvent.Loading event) {
        refresh(event.getConfig());
    }

    private static void onReloaded(ModConfigEvent.Reloading event) {
        refresh(event.getConfig());
    }

    private static void onUnloaded(ModConfigEvent.Unloading event) {
        if (event.getConfig().getSpec() == SPEC) {
            active = DEFAULT;
            revision++;
            ImBlockerCompat.sync();
        }
    }

    private static void refresh(ModConfig config) {
        if (config.getSpec() == SPEC && SPEC.isLoaded()) {
            refreshLoaded();
        }
    }

    private static void refreshLoaded() {
        active = new Options(
                IRIS_SHADER_COMPAT.get(),
                IRIS_BEAM_GLOW_COMPAT.get(),
                PRESERVE_FULL_BRIGHT_LIGHTMAP.get(),
                FIX_OFF_SCREEN_BLOCK_ENTITY_CULLING.get(),
                DISTANT_EMITTER_BEAM.get(),
                DISTANT_EMITTER_BEAM_RANGE.get(),
                IMBLOCKER_UNBOUND_COMPAT.get(),
                FIX_SABLE_SUBLEVEL_RENDERING.get(),
                VIVECRAFT_TELESCOPE_COMPAT.get(),
                RENDER_SPACESUITS.get()
        );
        revision++;
        ImBlockerCompat.sync();
    }

    public record Options(
            boolean irisShaderCompat,
            boolean irisBeamGlowCompat,
            boolean preserveFullBrightLightmap,
            boolean fixOffScreenBlockEntityCulling,
            boolean distantEmitterBeam,
            int distantEmitterBeamRange,
            boolean imBlockerUnboundCompat,
            boolean fixSableSubLevelRendering,
            boolean vivecraftTelescopeCompat,
            boolean renderSpacesuits
    ) {}
}
