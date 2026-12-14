package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.space.ShipFleetManager;
import me.moltea.unbound.item.ShipItem;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 拦截通过飞船物品直接右键放置新星舰，在消耗物品前校验每玩家星舰数量上限。
 */
@Mixin(value = ShipItem.class, remap = false)
abstract class ShipItemLimitMixin {
    @Inject(method = "useOn", at = @At("HEAD"), cancellable = true)
    private void unboundTweaks$limitShipItemPlacement(
            UseOnContext context,
            CallbackInfoReturnable<InteractionResult> cir
    ) {
        if (context.getLevel() instanceof ServerLevel
                && context.getPlayer() instanceof ServerPlayer player
                && !ShipFleetManager.checkAndNotifyBuildLimit(player)) {
            cir.setReturnValue(InteractionResult.FAIL);
        }
    }
}
