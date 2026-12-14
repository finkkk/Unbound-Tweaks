package io.github.finkkk.unboundtweaks.boss;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import java.io.IOException;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * {@code /unboundtweaks boss ...} 管理指令注册与执行。
 */
public final class BossCommands {
    private static final DynamicCommandExceptionType UNKNOWN_BOSS =
            new DynamicCommandExceptionType(id -> Component.literal("Unknown Unbound boss: " + id));
    private static final DynamicCommandExceptionType UPDATE_FAILED =
            new DynamicCommandExceptionType(reason -> Component.literal("Boss settings unchanged. " + reason));

    private BossCommands() {}

    public static LiteralArgumentBuilder<CommandSourceStack> commandNode() {
        return Commands.literal("boss")
                .requires(BossCommands::canManage)
                .then(Commands.literal("ui")
                        .requires(source -> TweaksConfig.options().canEditBosses())
                        .executes(context -> BossEditor.open(context.getSource().getPlayerOrException())))
                .then(Commands.literal("get")
                        .executes(context -> describe(context, null))
                        .then(Commands.literal("global").executes(context -> describe(context, null)))
                        .then(bossId().executes(context -> describe(context, requireBoss(context)))))
                .then(Commands.literal("set")
                        .then(addSetOptions(Commands.literal("global"), false))
                        .then(addSetOptions(bossId(), true)))
                .then(Commands.literal("reset")
                        .then(Commands.literal("all").executes(context -> reset(context, null, true)))
                        .then(Commands.literal("global").executes(context -> reset(context, null, false)))
                        .then(bossId().executes(context -> reset(context, requireBoss(context), false))))
                .then(Commands.literal("reload").executes(BossCommands::reload));
    }

    /**
     * 校验调用源是否允许管理 Boss 倍率。
     * <p>
     * 玩家需同时满足指令权限等级 >= 2 且在服务端 OP 名单内（确保撤销 OP 后立即失效，单人开作弊房主也属于 OP）；
     * 非实体源仅放行权限等级 4 的服务端控制台，拒绝普通命令方块（权限等级 2）或实体代理执行。
     */
    public static boolean canManage(CommandSourceStack source) {
        if (!TweaksConfig.options().bossMultipliers()) {
            return false;
        }
        if (source.getEntity() instanceof ServerPlayer player) {
            return source.hasPermission(2) && source.getServer().getPlayerList().isOp(player.getGameProfile());
        }
        return source.getEntity() == null && source.hasPermission(4);
    }

    private static ArgumentBuilder<CommandSourceStack, ?> addSetOptions(
            ArgumentBuilder<CommandSourceStack, ?> target, boolean individual) {
        return target.then(setOption("health", individual, true)).then(setOption("damage", individual, false));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> setOption(
            String name, boolean individual, boolean health) {
        return Commands.literal(name).then(Commands.argument("multiplier",
                        DoubleArgumentType.doubleArg(BossSettings.MIN_MULTIPLIER, BossSettings.MAX_MULTIPLIER))
                .executes(context -> set(context, individual ? requireBoss(context) : null, health)));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, ResourceLocation> bossId() {
        return Commands.argument("boss_id", ResourceLocationArgument.id())
                .suggests((context, builder) -> SharedSuggestionProvider.suggestResource(BossCatalog.bossIds(), builder));
    }

    private static ResourceLocation requireBoss(CommandContext<CommandSourceStack> context)
            throws CommandSyntaxException {
        ResourceLocation id = ResourceLocationArgument.getId(context, "boss_id");
        if (!BossCatalog.isKnownBoss(id)) {
            throw UNKNOWN_BOSS.create(id);
        }
        return id;
    }

    private static int describe(CommandContext<CommandSourceStack> context, ResourceLocation id) {
        CommandSourceStack source = context.getSource();
        BossSettings settings = BossTuning.of(source.getServer()).settings();
        if (id == null) {
            source.sendSuccess(() -> Component.literal("Global boss multipliers: " + format(settings.global())), false);
            return 1;
        }

        BossSettings.Multipliers local = settings.override(id);
        BossSettings.Multipliers effective = settings.effective(id);
        String attributes = describeDefaultAttributes(id, effective);
        source.sendSuccess(() -> Component.literal(id + " | Global: " + format(settings.global())
                + " | Individual: " + format(local) + " | Combined: " + format(effective) + attributes), false);
        return 1;
    }

    private static String describeDefaultAttributes(ResourceLocation id, BossSettings.Multipliers effective) {
        AttributeSupplier attributes = BossCatalog.defaultAttributes(id);
        if (attributes == null) {
            return "";
        }
        return " | Default attributes: "
                + preview(attributes, Attributes.MAX_HEALTH, effective.health()) + " HP, "
                + preview(attributes, Attributes.ATTACK_DAMAGE, effective.damage()) + " attack";
    }

    private static String preview(AttributeSupplier supplier, Holder<Attribute> attribute, double multiplier) {
        if (!supplier.hasAttribute(attribute)) {
            return "n/a";
        }
        double base = supplier.getValue(attribute);
        double calculated = base * multiplier;
        double actual = attribute.value().sanitizeValue(calculated);
        return String.format(Locale.ROOT, "%.2f -> %.2f%s", base, actual,
                actual == calculated ? "" : " (capped)");
    }

    private static String format(BossSettings.Multipliers values) {
        return String.format(Locale.ROOT, "health ×%.4g, damage ×%.4g", values.health(), values.damage());
    }

    private static int set(CommandContext<CommandSourceStack> context, ResourceLocation id, boolean health)
            throws CommandSyntaxException {
        var server = context.getSource().getServer();
        BossTuning tuning = BossTuning.of(server);
        BossSettings settings = tuning.settings();
        BossSettings.Multipliers current = id == null ? settings.global() : settings.override(id);
        double multiplier = DoubleArgumentType.getDouble(context, "multiplier");
        try {
            var replacement = health ? current.withHealth(multiplier) : current.withDamage(multiplier);
            tuning.save(server, id == null ? settings.withGlobal(replacement) : settings.withOverride(id, replacement));
        } catch (IOException | IllegalArgumentException exception) {
            throw UPDATE_FAILED.create(exception.getMessage());
        }
        return describe(context, id);
    }

    private static int reset(CommandContext<CommandSourceStack> context, ResourceLocation id, boolean all)
            throws CommandSyntaxException {
        var server = context.getSource().getServer();
        BossTuning tuning = BossTuning.of(server);
        BossSettings settings = tuning.settings();
        try {
            BossSettings replacement = all ? BossSettings.DEFAULT : id == null
                    ? settings.withGlobal(BossSettings.Multipliers.IDENTITY)
                    : settings.withOverride(id, BossSettings.Multipliers.IDENTITY);
            tuning.save(server, replacement);
        } catch (IOException | IllegalArgumentException exception) {
            throw UPDATE_FAILED.create(exception.getMessage());
        }
        return describe(context, id);
    }

    private static int reload(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var server = context.getSource().getServer();
        try {
            BossTuning.of(server).reload(server);
        } catch (IOException exception) {
            throw UPDATE_FAILED.create(exception.getMessage());
        }
        context.getSource().sendSuccess(() -> Component.literal("Reloaded Unbound boss settings."), false);
        return 1;
    }
}
