package io.github.finkkk.unboundtweaks.space;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.github.finkkk.unboundtweaks.ServerAccess;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.TweaksConfig.ShipScuttlerPermission;
import io.github.finkkk.unboundtweaks.item.TweaksItems;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import me.moltea.unbound.entity.RocketEntity;
import me.moltea.unbound.rover.RoverEntity;
import me.moltea.unbound.space.ShipEntity;
import me.moltea.unbound.space.ship.ShipBeaconItem;
import me.moltea.unbound.space.ship.ShipRecords;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * 飞船损毁器的右键交互拦截、权限控制、召舰信标二次确认与彻底销毁逻辑。
 * <p>
 * 彻底损毁采用 {@code ejectPassengers() + discard() + ShipRecords.forget(...)}：
 * <ul>
 *   <li>通过 {@code DISCARDED} 移除实体，触发 Unbound 的船舱疏散（{@code Boarding.removed}）与停泊位释放
 *       （{@code Berths.removed}），同时避开 {@code KILLED} 触发的残骸打捞与货物返还（{@code Rescue.removed}）；</li>
 *   <li>主动调用 {@link ShipRecords#forget(MinecraftServer, UUID)} 清除世界存档记录表与召舰队列，彻底消除僵尸数据。</li>
 * </ul>
 */
public final class ShipScuttler {
    static final String BEACON_BOUND_TAG = "unboundtweaks_beacon_bound";
    /** 首次提示后至少间隔 250ms 才接受二次确认，防止单次点击双包或手抖误删。 */
    static final long MIN_CONFIRM_DELAY_NANOS = TimeUnit.MILLISECONDS.toNanos(250);
    /** 已绑定召舰信标的星舰二次确认有效窗口（8 秒）。 */
    static final long CONFIRM_WINDOW_NANOS = TimeUnit.SECONDS.toNanos(8);
    private static final int MAX_CONTAINER_DEPTH = 3;

    private static final Map<MinecraftServer, Map<UUID, PendingConfirm>> PENDING = new IdentityHashMap<>();

    private ShipScuttler() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, ShipScuttler::onEntityInteractSpecific);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, ShipScuttler::onEntityInteract);
        NeoForge.EVENT_BUS.addListener(ShipScuttler::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener(ShipScuttler::onServerStopped);
    }

    /** 由 {@link io.github.finkkk.unboundtweaks.mixin.ShipBeaconBindMixin} 在召舰信标成功绑定星舰时调用。 */
    public static void markBeaconBound(ShipEntity ship) {
        if (ship != null) {
            ship.getPersistentData().putBoolean(BEACON_BOUND_TAG, true);
        }
    }

    public static LiteralArgumentBuilder<CommandSourceStack> commandNode() {
        return Commands.literal("scuttler")
                .requires(ServerAccess::canConfigure)
                .then(Commands.literal("permission")
                        .executes(ShipScuttler::describePermission)
                        .then(Commands.literal("op").executes(ctx -> setPermission(ctx, ShipScuttlerPermission.OP)))
                        .then(Commands.literal("all").executes(ctx -> setPermission(ctx, ShipScuttlerPermission.ALL))));
    }

    private static int describePermission(CommandContext<CommandSourceStack> context) {
        ShipScuttlerPermission current = TweaksConfig.options().shipScuttlerPermission();
        context.getSource().sendSuccess(
                () -> Component.translatable("unboundtweaks.scuttler.command.current",
                        permissionLabel(current)),
                false
        );
        return 1;
    }

    private static int setPermission(CommandContext<CommandSourceStack> context, ShipScuttlerPermission target) {
        TweaksConfig.setShipScuttlerPermission(target);
        context.getSource().sendSuccess(
                () -> Component.translatable("unboundtweaks.scuttler.command.updated",
                        permissionLabel(target)),
                true
        );
        return 1;
    }

    private static Component permissionLabel(ShipScuttlerPermission permission) {
        return Component.translatable("unboundtweaks.scuttler.permission." + permission.commandName());
    }

    private static void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (event.isCanceled() || !isTargetCraft(event.getItemStack(), event.getTarget())) {
            return;
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.sidedSuccess(event.getLevel().isClientSide()));
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof ServerPlayer player) {
            useOnCraft(player, event.getTarget(), System.nanoTime());
        }
    }

    private static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.isCanceled() || !isTargetCraft(event.getItemStack(), event.getTarget())) {
            return;
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.sidedSuccess(event.getLevel().isClientSide()));
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof ServerPlayer player) {
            useOnCraft(player, event.getTarget(), System.nanoTime());
        }
    }

    private static boolean isTargetCraft(ItemStack stack, Entity target) {
        return stack.is(TweaksItems.SHIP_SCUTTLER.get())
                && (target instanceof ShipEntity || target instanceof RocketEntity || target instanceof RoverEntity);
    }

    static boolean canUse(ServerPlayer player) {
        if (player == null || !player.isAlive() || player.isSpectator() || player.hasDisconnected()) {
            return false;
        }
        ShipScuttlerPermission mode = TweaksConfig.options().shipScuttlerPermission();
        if (mode == ShipScuttlerPermission.ALL) {
            return true;
        }
        return ServerAccess.isOperator(player);
    }

    static boolean useOnCraft(ServerPlayer player, Entity target, long nowNanos) {
        if (!target.isAlive() || target.isRemoved()) {
            return false;
        }
        if (!canUse(player)) {
            player.displayClientMessage(
                    Component.translatable("unboundtweaks.scuttler.denied").withStyle(ChatFormatting.RED),
                    true
            );
            return false;
        }
        if (target instanceof ShipEntity ship) {
            return scuttleShip(player, ship, nowNanos);
        }
        if (target instanceof RocketEntity rocket) {
            scuttleRocket(player, rocket);
            return true;
        }
        if (target instanceof RoverEntity rover) {
            scuttleRover(player, rover);
            return true;
        }
        return false;
    }

    private static boolean scuttleShip(ServerPlayer player, ShipEntity ship, long nowNanos) {
        ServerLevel level = player.serverLevel();
        MinecraftServer server = level.getServer();
        Component shipName = shipDisplayName(ship);

        if (isBoundToBeacon(server, player, ship)) {
            ConfirmState state = evaluateConfirm(server, player.getUUID(), ship.getUUID(), nowNanos);
            if (state == ConfirmState.DEBOUNCED) {
                return false;
            }
            if (state == ConfirmState.NEEDS_CONFIRM) {
                long seconds = TimeUnit.NANOSECONDS.toSeconds(CONFIRM_WINDOW_NANOS);
                player.displayClientMessage(
                        Component.translatable("unboundtweaks.scuttler.beacon_confirm", shipName, seconds)
                                .withStyle(ChatFormatting.GOLD),
                        true
                );
                level.playSound(null, ship.getX(), ship.getY(), ship.getZ(),
                        SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 0.8F, 0.85F);
                return false;
            }
        } else {
            clearConfirm(server, player.getUUID());
        }

        double x = ship.getX();
        double y = ship.getY() + ship.getBbHeight() * 0.5;
        double z = ship.getZ();
        UUID shipId = ship.getUUID();

        // 先驱离所有骑乘者，再以 DISCARDED 移除并主动清理 ShipRecords，确保零残骸返还与零记录残留。
        ship.ejectPassengers();
        ship.discard();
        ShipRecords.forget(server, shipId);

        playDestructionEffects(level, x, y, z);
        player.displayClientMessage(
                Component.translatable("unboundtweaks.scuttler.destroyed", shipName).withStyle(ChatFormatting.YELLOW),
                true
        );
        return true;
    }

    private static void scuttleRocket(ServerPlayer player, RocketEntity rocket) {
        ServerLevel level = player.serverLevel();
        clearConfirm(level.getServer(), player.getUUID());
        double x = rocket.getX();
        double y = rocket.getY() + rocket.getBbHeight() * 0.5;
        double z = rocket.getZ();

        rocket.ejectPassengers();
        rocket.discard();

        playDestructionEffects(level, x, y, z);
        player.displayClientMessage(
                Component.translatable("unboundtweaks.scuttler.destroyed_rocket").withStyle(ChatFormatting.YELLOW),
                true
        );
    }

    private static void scuttleRover(ServerPlayer player, RoverEntity rover) {
        ServerLevel level = player.serverLevel();
        clearConfirm(level.getServer(), player.getUUID());
        Component craftName = rover.hasCustomName() && rover.getCustomName() != null
                ? rover.getCustomName()
                : rover.getDisplayName();
        double x = rover.getX();
        double y = rover.getY() + rover.getBbHeight() * 0.5;
        double z = rover.getZ();

        // 以 DISCARDED 移除探测车/潜艇：避开 KILLED 的货舱散落（spill），
        // 同时触发 RoverEntity.onRemoval 释放泊位（Berths）、Langust 绑定与氧气区。
        rover.ejectPassengers();
        rover.discard();

        playDestructionEffects(level, x, y, z);
        player.displayClientMessage(
                Component.translatable("unboundtweaks.scuttler.destroyed", craftName).withStyle(ChatFormatting.YELLOW),
                true
        );
    }

    private static void playDestructionEffects(ServerLevel level, double x, double y, double z) {
        level.sendParticles(ParticleTypes.LARGE_SMOKE, x, y, z, 20, 1.0, 0.7, 1.0, 0.04);
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK, x, y, z, 28, 1.1, 0.8, 1.1, 0.12);
        level.playSound(null, x, y, z, SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 0.9F, 1.15F);
    }

    private static Component shipDisplayName(ShipEntity ship) {
        if (ship.hasCustomName()) {
            return ship.getCustomName();
        }
        var base = ship.base();
        return base != null ? base.title() : ship.getDisplayName();
    }

    /**
     * 双重检测星舰是否被召舰信标（{@code unbound:ship_beacon}）绑定过：
     * <ol>
     *   <li>优先检查由 {@code ShipBeaconBindMixin} 写入的实体持久标记（离线玩家或箱内信标也能命中）；</li>
     *   <li>兜底扫描操作者及所有在线玩家的背包、末影箱与内嵌容器，兼容安装本工具前已绑定的旧星舰。</li>
     * </ol>
     */
    static boolean isBoundToBeacon(MinecraftServer server, ServerPlayer actor, ShipEntity ship) {
        if (ship.getPersistentData().getBoolean(BEACON_BOUND_TAG)) {
            return true;
        }
        UUID targetId = ship.getUUID();
        if (playerCarriesBeaconFor(actor, targetId)) {
            return true;
        }
        for (ServerPlayer other : server.getPlayerList().getPlayers()) {
            if (other != actor && playerCarriesBeaconFor(other, targetId)) {
                return true;
            }
        }
        return false;
    }

    private static boolean playerCarriesBeaconFor(ServerPlayer player, UUID shipId) {
        return containerHasBeaconFor(player.getInventory(), shipId)
                || containerHasBeaconFor(player.getEnderChestInventory(), shipId);
    }

    private static boolean containerHasBeaconFor(Container container, UUID shipId) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (stackHasBeaconFor(container.getItem(i), shipId, 0)) {
                return true;
            }
        }
        return false;
    }

    private static boolean stackHasBeaconFor(ItemStack stack, UUID shipId, int depth) {
        if (stack.isEmpty()) {
            return false;
        }
        UUID linked = ShipBeaconItem.ship(stack);
        if (shipId.equals(linked)) {
            return true;
        }
        if (depth >= MAX_CONTAINER_DEPTH) {
            return false;
        }
        ItemContainerContents container = stack.get(DataComponents.CONTAINER);
        if (container != null) {
            for (ItemStack inner : container.nonEmptyItems()) {
                if (stackHasBeaconFor(inner, shipId, depth + 1)) {
                    return true;
                }
            }
        }
        BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
        if (bundle != null) {
            for (ItemStack inner : bundle.items()) {
                if (stackHasBeaconFor(inner, shipId, depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    enum ConfirmState {
        NEEDS_CONFIRM,
        DEBOUNCED,
        CONFIRMED
    }

    static ConfirmState evaluateConfirm(MinecraftServer server, UUID playerId, UUID shipId, long nowNanos) {
        if (server == null || server.isStopped()) {
            return ConfirmState.NEEDS_CONFIRM;
        }
        synchronized (PENDING) {
            Map<UUID, PendingConfirm> perPlayer = PENDING.computeIfAbsent(server, key -> new HashMap<>());
            PendingConfirm existing = perPlayer.get(playerId);
            if (existing != null && existing.shipId().equals(shipId)) {
                long elapsed = nowNanos - existing.createdAtNanos();
                if (elapsed >= 0L && elapsed < MIN_CONFIRM_DELAY_NANOS) {
                    return ConfirmState.DEBOUNCED;
                }
                if (elapsed >= MIN_CONFIRM_DELAY_NANOS && elapsed <= CONFIRM_WINDOW_NANOS) {
                    perPlayer.remove(playerId);
                    return ConfirmState.CONFIRMED;
                }
            }
            perPlayer.put(playerId, new PendingConfirm(shipId, nowNanos));
            return ConfirmState.NEEDS_CONFIRM;
        }
    }

    private static void clearConfirm(MinecraftServer server, UUID playerId) {
        if (server == null) {
            return;
        }
        synchronized (PENDING) {
            Map<UUID, PendingConfirm> perPlayer = PENDING.get(server);
            if (perPlayer != null) {
                perPlayer.remove(playerId);
            }
        }
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            clearConfirm(player.serverLevel().getServer(), player.getUUID());
        }
    }

    private static void onServerStopped(ServerStoppedEvent event) {
        synchronized (PENDING) {
            PENDING.remove(event.getServer());
        }
    }

    private record PendingConfirm(UUID shipId, long createdAtNanos) {}
}
