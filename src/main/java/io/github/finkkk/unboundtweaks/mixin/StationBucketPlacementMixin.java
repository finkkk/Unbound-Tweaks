package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.space.StationBuildGuard;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BucketItem.class)
abstract class StationBucketPlacementMixin {
    @Inject(method = "emptyContents(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/BlockHitResult;Lnet/minecraft/world/item/ItemStack;)Z",
            at = @At(value = "INVOKE", target = "Ljava/util/Optional;isPresent()Z"), cancellable = true)
    private void unboundtweaks$guardFluidPlacement(Player player, Level level, BlockPos pos, BlockHitResult hit,
                                                   ItemStack stack, CallbackInfoReturnable<Boolean> callback) {
        // After vanilla resolves waterlogging and the adjacent-block fallback, before it changes the world.
        if (player != null && level instanceof ServerLevel serverLevel
                && !StationBuildGuard.canEmptyContainer(serverLevel, player, pos)) {
            callback.setReturnValue(false);
        }
    }
}
