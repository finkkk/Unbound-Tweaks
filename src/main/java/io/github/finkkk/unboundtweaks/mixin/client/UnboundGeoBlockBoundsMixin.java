package io.github.finkkk.unboundtweaks.mixin.client;

import io.github.finkkk.unboundtweaks.client.SableRenderCompat;
import me.moltea.unbound.mc.render.geo.GeoBlockBase;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 修复 Unbound 的 GeckoLib 方块实体（如创造电池块、燃油发电机等走 {@code WiredBlockRenderer} 的机器）
 * 在 Sable 物理化子世界（SubLevel）中被 NeoForge 全局方块实体视锥剔除导致隐身的问题。
 * <p>
 * {@link GeoBlockBase#getRenderBoundingBox} 返回的是围绕 {@code blockEntity.getBlockPos()}（位于数千万格外的
 * SubLevel Plot 坐标）构建的有限包围盒；NeoForge 在调用 Sable 的坐标变换包装之前先用主世界视锥裁剪，
 * 导致该包围盒永远不可见。对位于 Sable SubLevel 内的方块实体返回 {@link AABB#INFINITE}，即可交由 Sable 正确渲染。
 */
@Mixin(value = GeoBlockBase.class, remap = false)
abstract class UnboundGeoBlockBoundsMixin {
    @Inject(method = "getRenderBoundingBox", at = @At("HEAD"), cancellable = true)
    private void unboundTweaks$expandSubLevelBounds(BlockEntity blockEntity, CallbackInfoReturnable<AABB> cir) {
        if (SableRenderCompat.isInSubLevel(blockEntity)) {
            cir.setReturnValue(AABB.INFINITE);
        }
    }
}
