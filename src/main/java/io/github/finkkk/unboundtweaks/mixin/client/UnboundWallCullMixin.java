package io.github.finkkk.unboundtweaks.mixin.client;

import io.github.finkkk.unboundtweaks.client.SableRenderCompat;
import me.moltea.unbound.client.render.WallCull;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 防止 EntityCulling 的主世界遮挡检测经由 {@link WallCull#hidden} 误杀位于 Sable SubLevel 内的 Unbound 机器。
 */
@Mixin(value = WallCull.class, remap = false)
abstract class UnboundWallCullMixin {
    @Inject(method = "hidden", at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$skipSubLevelWallCull(
            BlockEntity blockEntity,
            Vec3 cameraPos,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (SableRenderCompat.isInSubLevel(blockEntity)) {
            cir.setReturnValue(false);
        }
    }
}
