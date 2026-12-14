package io.github.finkkk.unboundtweaks.mixin.client;

import io.github.finkkk.unboundtweaks.client.ClientTweaksConfig;
import me.moltea.unbound.mc.render.block.ModBlockRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * 修复 Unbound 0.17.0 离屏方块实体渲染器在 NeoForge 1.21.1 下被错误视锥剔除导致闪烁消失的问题。
 * <p>
 * Unbound 的 {@link ModBlockRenderer}（涵盖空间站核心 {@code StationCoreRenderer} 渲染的背景飞船与旋转结构，
 * 以及星门、轨道发射台等共 11 个离屏渲染器）虽然覆写了原版的 {@code shouldRenderOffScreen() = true}，
 * 但未覆写 NeoForge 扩展接口 {@code IBlockEntityRendererExtension#getRenderBoundingBox(T)}。
 * NeoForge 在 {@code LevelRenderer#renderLevel} 中即便对 {@code globalBlockEntities} 仍会按
 * {@code getRenderBoundingBox} 执行视锥剔除，导致默认退化为单格 {@code 1x1x1} 包围盒——只要单个核心方块
 * 移出视野边缘，几十到数百格外的背景飞船与旋转结构就会瞬间整组消失并随视角微动反复闪烁。
 */
@Mixin(value = ModBlockRenderer.class, remap = false)
public abstract class UnboundBlockRendererBoundsMixin<T extends BlockEntity> implements BlockEntityRenderer<T> {
    @Shadow
    public abstract boolean shouldRenderOffScreen();

    @Override
    public AABB getRenderBoundingBox(T blockEntity) {
        if (ClientTweaksConfig.options().fixOffScreenBlockEntityCulling() && this.shouldRenderOffScreen()) {
            return AABB.INFINITE;
        }
        return new AABB(blockEntity.getBlockPos());
    }
}
