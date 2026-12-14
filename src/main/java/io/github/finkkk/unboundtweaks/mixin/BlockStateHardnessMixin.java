package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.block.TweakedBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在查询方块破坏速度（硬度）时按服务端配置动态覆写星门与主宰祭坛的硬度。
 * <p>
 * 通过查询拦截而非修改注册表中的原方块属性，确保旧存档已放置的方块立即生效，且保留原方块 ID、方块实体和战利品表。
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
abstract class BlockStateHardnessMixin {
    @Shadow
    public abstract boolean is(ResourceKey<Block> key);

    @Inject(method = "getDestroySpeed", at = @At("HEAD"), cancellable = true)
    private void unboundTweaks$hardness(BlockGetter level, BlockPos position, CallbackInfoReturnable<Float> result) {
        var options = TweaksConfig.options();
        if (options.bossAltarProtection() && is(TweakedBlocks.BOSS_ALTAR)) {
            result.setReturnValue(TweakedBlocks.UNBREAKABLE_HARDNESS);
        } else if (options.stargateMining() && (is(TweakedBlocks.GATE_FRAME) || is(TweakedBlocks.GATE_CORE))) {
            result.setReturnValue(TweakedBlocks.STARGATE_HARDNESS);
        }
    }
}
