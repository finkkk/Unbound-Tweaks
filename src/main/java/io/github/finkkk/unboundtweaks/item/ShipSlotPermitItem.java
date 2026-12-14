package io.github.finkkk.unboundtweaks.item;

import io.github.finkkk.unboundtweaks.space.ShipFleetManager;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/**
 * 星舰扩容许可物品：手持右键消耗 1 个，将当前玩家的可建造星舰额度永久 +1（不超过服务器允许的最高星舰持有上限）。
 */
public final class ShipSlotPermitItem extends Item {
    private static final int USE_COOLDOWN_TICKS = 10;

    public ShipSlotPermitItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand usedHand) {
        ItemStack stack = player.getItemInHand(usedHand);
        if (level.isClientSide()) {
            return InteractionResultHolder.success(stack);
        }
        if (player instanceof ServerPlayer serverPlayer) {
            player.getCooldowns().addCooldown(this, USE_COOLDOWN_TICKS);
            if (ShipFleetManager.useQuotaPermit(serverPlayer, stack)) {
                return InteractionResultHolder.consume(stack);
            }
        }
        return InteractionResultHolder.fail(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.unboundtweaks.ship_slot_permit.desc").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.unboundtweaks.ship_slot_permit.hint").withStyle(ChatFormatting.AQUA));
    }
}
