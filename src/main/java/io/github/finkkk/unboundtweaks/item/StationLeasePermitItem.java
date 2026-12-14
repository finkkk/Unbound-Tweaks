package io.github.finkkk.unboundtweaks.item;

import io.github.finkkk.unboundtweaks.space.StationLeaseManager;
import java.util.List;
import me.moltea.unbound.space.emitter.OrbitalHeartBlockEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

/**
 * 空间站续期许可物品：手持右键消耗 1 张，按服务端配置延长太空站的现实时间有效期。
 * <p>
 * 支持对着地面轨道发射台核心右键精准续期该站、在空间站内右键续期当前站，
 * 或在任意位置右键自动续期最紧急的所属/团队空间站（也可在太空站管理终端中指定站点续期）。
 */
public final class StationLeasePermitItem extends Item {
    private static final int USE_COOLDOWN_TICKS = 10;

    public StationLeasePermitItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        if (player == null) {
            return InteractionResult.PASS;
        }
        // 仅在点击地面轨道发射台核心时拦截方块交互并精准为该发射台绑定的空间站续期；其他方块走正常右键使用。
        if (!(level.getBlockEntity(context.getClickedPos()) instanceof OrbitalHeartBlockEntity)) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            player.getCooldowns().addCooldown(this, USE_COOLDOWN_TICKS);
            if (StationLeaseManager.useLeasePermit(serverPlayer, context.getItemInHand(), context.getClickedPos())) {
                return InteractionResult.CONSUME;
            }
        }
        return InteractionResult.FAIL;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand usedHand) {
        ItemStack stack = player.getItemInHand(usedHand);
        if (level.isClientSide()) {
            return InteractionResultHolder.success(stack);
        }
        if (player instanceof ServerPlayer serverPlayer) {
            player.getCooldowns().addCooldown(this, USE_COOLDOWN_TICKS);
            if (StationLeaseManager.useLeasePermit(serverPlayer, stack, null)) {
                return InteractionResultHolder.consume(stack);
            }
        }
        return InteractionResultHolder.fail(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.unboundtweaks.station_lease_permit.desc").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.unboundtweaks.station_lease_permit.hint").withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.translatable("item.unboundtweaks.station_lease_permit.warning").withStyle(ChatFormatting.RED));
    }
}
