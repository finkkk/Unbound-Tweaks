package io.github.finkkk.unboundtweaks.mixin.client;

import io.github.finkkk.unboundtweaks.client.ClientTweaksConfig;
import me.moltea.unbound.client.Quality;
import me.moltea.unbound.client.space.StationSky;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 修复 Unbound 0.17.0 空间站背景交通飞船每帧随机闪烁/消失与机身尾焰错位的问题。
 * <p>
 * Unbound 原版 {@code StationSky.ships()} 直接调用 {@code Quality.particles(3)}，而
 * {@code Quality.particles(int)} 是面向离散粒子生成的随机取整器（内部调用
 * {@code ThreadLocalRandom.current().nextFloat()}）。当粒子倍率非整数时（例如 Unbound
 * 设为 {@code half}（0.5× → 1.5）或 {@code extra}（1.5× → 4.5），或原版粒子设为“少量”），
 * 每帧渲染（包括 ESC 暂停界面下）都会随机在两个飞船数量间反复跳变；更糟的是
 * {@code StationSky.traffic()}（尾焰）与 {@code StationCoreRenderer.crafts()}（船身方块）
 * 各自独立调用一次 {@code StationSky.ships()}，导致两者随机结果不一致、出现机身消失只剩尾焰
 * 或整艘飞船高频闪烁以及航道相位瞬移的现象。
 * <p>
 * 此处改为确定性的四舍五入 {@code Math.max(1, Math.round(3.0F * Quality.particles()))}，
 * 保证船身与尾焰始终使用完全一致且恒定的飞船数量。
 */
@Mixin(value = StationSky.class, remap = false)
public abstract class UnboundStationSkyMixin {
    @Inject(method = "ships", at = @At("HEAD"), cancellable = true)
    private static void unboundtweaks$deterministicTrafficShips(CallbackInfoReturnable<Integer> cir) {
        if (!ClientTweaksConfig.options().fixOffScreenBlockEntityCulling()) {
            return;
        }
        if (!StationSky.traffic || !Quality.skyMotion()) {
            cir.setReturnValue(0);
            return;
        }
        cir.setReturnValue(Math.max(1, Math.round(3.0F * Quality.particles())));
    }
}
