package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.block.TweakedBlocks;
import net.minecraft.core.Holder;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在查询抗爆值时按服务端配置动态覆写主宰祭坛的抗爆性。
 * <p>
 * Unbound 的 {@code BossAltarBlock} 未覆写带上下文的 {@code getExplosionResistance}，
 * 因此注入 {@link Block#getExplosionResistance()} 即可同时覆盖爆炸计算与外部查询，且关闭开关后自动恢复原值。
 */
@Mixin(Block.class)
abstract class BlockBlastResistanceMixin {
    @Shadow
    public abstract Holder.Reference<Block> builtInRegistryHolder();

    @Inject(method = "getExplosionResistance", at = @At("HEAD"), cancellable = true)
    private void unboundTweaks$altarBlastResistance(CallbackInfoReturnable<Float> result) {
        if (TweaksConfig.options().bossAltarProtection() && builtInRegistryHolder().is(TweakedBlocks.BOSS_ALTAR)) {
            result.setReturnValue(TweakedBlocks.ALTAR_BLAST_RESISTANCE);
        }
    }
}
