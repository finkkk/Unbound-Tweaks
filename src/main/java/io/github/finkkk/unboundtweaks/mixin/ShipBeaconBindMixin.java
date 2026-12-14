package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.space.ShipScuttler;
import me.moltea.unbound.space.ShipEntity;
import me.moltea.unbound.space.ship.ShipBeaconItem;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在召舰信标成功绑定星舰时记录持久标记，供飞船损毁器执行二次确认保护。
 */
@Mixin(value = ShipBeaconItem.class, remap = false)
abstract class ShipBeaconBindMixin {
    @Inject(method = "bind", at = @At("RETURN"))
    private static void unboundTweaks$markBeaconBound(
            ItemStack stack, ShipEntity ship, Player player, CallbackInfoReturnable<InteractionResult> cir) {
        InteractionResult result = cir.getReturnValue();
        if (result != null && result.consumesAction() && ship != null && !ship.level().isClientSide()) {
            ShipScuttler.markBeaconBound(ship);
        }
    }
}
