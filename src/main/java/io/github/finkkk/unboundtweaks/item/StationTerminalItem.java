package io.github.finkkk.unboundtweaks.item;

import io.github.finkkk.unboundtweaks.space.StationManager;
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
 * 太空站管理终端物品：右键打开全服太空站管理界面，查看各星球轨道太空站位置、占用情况与状态。
 * 地面发射器坐标仅对站主、团队成员及 OP 可见。
 */
public final class StationTerminalItem extends Item {
    public StationTerminalItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand usedHand) {
        ItemStack stack = player.getItemInHand(usedHand);
        if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
            StationManager.openTerminal(serverPlayer);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.unboundtweaks.station_terminal.desc").withStyle(ChatFormatting.GRAY));
    }
}
