package io.github.finkkk.unboundtweaks.item;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/**
 * 飞船损毁器物品。
 * <p>
 * 右键点击 Unbound 飞船、星舰或火箭时，由 {@link io.github.finkkk.unboundtweaks.space.ShipScuttler}
 * 拦截实体交互并在服务端执行权限校验、信标二次确认与彻底销毁。
 */
public final class ShipScuttlerItem extends Item {
    public ShipScuttlerItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.unboundtweaks.ship_scuttler.desc").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.unboundtweaks.ship_scuttler.warning").withStyle(ChatFormatting.RED));
    }
}
