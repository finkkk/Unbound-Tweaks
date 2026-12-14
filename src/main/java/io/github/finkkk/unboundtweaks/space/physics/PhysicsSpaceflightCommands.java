package io.github.finkkk.unboundtweaks.space.physics;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.finkkk.unboundtweaks.ServerAccess;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

public final class PhysicsSpaceflightCommands {
    private static final String KEY = "command.unboundtweaks.physics.";

    private PhysicsSpaceflightCommands() {}

    public static LiteralArgumentBuilder<CommandSourceStack> commandNode() {
        return Commands.literal("physics").requires(ServerAccess::canConfigure)
                .then(Commands.literal("status").executes(context -> status(context.getSource())))
                .then(Commands.literal("enabled").then(Commands.argument("value", BoolArgumentType.bool())
                        .executes(context -> {
                            boolean enabled = BoolArgumentType.getBool(context, "value");
                            TweaksConfig.setPhysicsSpaceflightEnabled(enabled);
                            if (!enabled) {
                                SablePresence.cancelPending(context.getSource().getServer());
                            }
                            return status(context.getSource());
                        })))
                .then(Commands.literal("requireUnlock").then(Commands.argument("value", BoolArgumentType.bool())
                        .executes(context -> {
                            TweaksConfig.setPhysicsSpaceflightRequirePlanetUnlock(BoolArgumentType.getBool(context, "value"));
                            return status(context.getSource());
                        })))
                .then(Commands.literal("minPlanets").then(Commands.argument("count", IntegerArgumentType.integer(0, 64))
                        .executes(context -> {
                            TweaksConfig.setPhysicsSpaceflightMinVisitedPlanets(IntegerArgumentType.getInteger(context, "count"));
                            return status(context.getSource());
                        })))
                .then(Commands.literal("cooldown").then(Commands.argument("ticks", IntegerArgumentType.integer(20, 1200))
                        .executes(context -> {
                            TweaksConfig.setPhysicsSpaceflightCooldown(IntegerArgumentType.getInteger(context, "ticks"));
                            return status(context.getSource());
                        })));
    }

    private static int status(CommandSourceStack source) {
        String engine = SablePresence.isSableLoaded()
                ? (SablePresence.isDimensionalSableLoaded() ? "delegated" : "native") : "absent";
        var options = TweaksConfig.physicsSpaceflight();
        source.sendSuccess(() -> Component.translatable(KEY + "status", Component.translatable(KEY + engine),
                Component.translatable(options.enabled() ? "options.on" : "options.off"),
                Component.translatable(options.requirePlanetUnlock() ? "options.on" : "options.off"),
                options.minVisitedPlanets(), options.cooldownTicks()), false);
        return 1;
    }
}
