package io.github.finkkk.unboundtweaks;

import com.mojang.brigadier.arguments.BoolArgumentType;
import io.github.finkkk.unboundtweaks.boss.BossCommands;
import io.github.finkkk.unboundtweaks.boss.BossEditor;
import io.github.finkkk.unboundtweaks.boss.BossTuning;
import io.github.finkkk.unboundtweaks.compat.SpaceCorpseCompat;
import io.github.finkkk.unboundtweaks.item.TweaksItems;
import io.github.finkkk.unboundtweaks.space.ShipFleetManager;
import io.github.finkkk.unboundtweaks.space.ShipScuttler;
import io.github.finkkk.unboundtweaks.space.SpaceChunkSaveFix;
import io.github.finkkk.unboundtweaks.space.StationBuildGuard;
import io.github.finkkk.unboundtweaks.space.StationLeaseManager;
import io.github.finkkk.unboundtweaks.space.StationManager;
import io.github.finkkk.unboundtweaks.space.StationResidueCleaner;
import io.github.finkkk.unboundtweaks.space.physics.PhysicsFlightPayloads;
import io.github.finkkk.unboundtweaks.space.physics.PhysicsSpaceflightCommands;
import io.github.finkkk.unboundtweaks.space.physics.SablePresence;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * 模组公共入口（双端加载）。
 * <p>
 * 仅装配服务端与双端共享能力；客户端专用逻辑隔离在 {@link io.github.finkkk.unboundtweaks.client.UnboundTweaksClient}
 * 中，避免专用服务器在类加载阶段接触任何客户端类型。
 */
@Mod(UnboundTweaks.MOD_ID)
public final class UnboundTweaks {
    public static final String MOD_ID = "unboundtweaks";
    public static final String UNBOUND_MOD_ID = "unbound";
    public static final String NETWORK_PROTOCOL = "1";

    public UnboundTweaks(IEventBus modBus, ModContainer container) {
        TweaksConfig.register(container);
        TweaksItems.register(modBus);
        BossTuning.register();
        ShipScuttler.register();
        ShipFleetManager.register();
        StationManager.register();
        StationLeaseManager.register();
        StationBuildGuard.register();
        SpaceChunkSaveFix.register();
        SpaceCorpseCompat.register();
        StationResidueCleaner.register();
        SablePresence.register();
        NeoForge.EVENT_BUS.addListener(UnboundTweaks::registerCommands);
        modBus.addListener(UnboundTweaks::registerPayloads);
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }

    public static ResourceLocation unboundId(String path) {
        return ResourceLocation.fromNamespaceAndPath(UNBOUND_MOD_ID, path);
    }

    private static void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(MOD_ID)
                .requires(source -> BossCommands.canManage(source) || ServerAccess.canConfigure(source))
                .then(BossCommands.commandNode())
                .then(ShipScuttler.commandNode())
                .then(ShipFleetManager.commandNode())
                .then(StationManager.commandNode())
                .then(PhysicsSpaceflightCommands.commandNode())
                .then(Commands.literal("spacesuit").requires(ServerAccess::canConfigure)
                        .then(Commands.literal("keepOnDeath")
                                .executes(context -> reportSpacesuitRetention(context.getSource()))
                                .then(Commands.argument("enabled", BoolArgumentType.bool()).executes(context -> {
                                    TweaksConfig.setKeepSpacesuitOnDeath(BoolArgumentType.getBool(context, "enabled"));
                                    return reportSpacesuitRetention(context.getSource());
                                })))));
    }

    private static int reportSpacesuitRetention(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal("keepSpacesuitOnDeath = " + TweaksConfig.keepSpacesuitOnDeath()), false);
        return 1;
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        // 所有自定义通信信道均声明为 optional，允许未安装附属模组的客户端正常加入仅启用服务端特性的服务器。
        var registrar = event.registrar(NETWORK_PROTOCOL).optional();
        BossEditor.registerPayloads(registrar);
        ShipFleetManager.registerPayloads(registrar);
        StationManager.registerPayloads(registrar);
        StationBuildGuard.registerPayloads(registrar);
        PhysicsFlightPayloads.register(registrar);
    }
}
