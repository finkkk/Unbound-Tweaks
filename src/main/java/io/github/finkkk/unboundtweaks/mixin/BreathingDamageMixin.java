package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.TweaksConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(targets = "me.moltea.unbound.life.Breathing", remap = false)
abstract class BreathingDamageMixin {
    @ModifyArg(method = "end(Lnet/minecraft/world/entity/LivingEntity;I)V", index = 3, at = @At(value = "INVOKE",
            target = "Lme/moltea/unbound/mc/world/Damage;hurt(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private static float unboundtweaks$scaleBreathingDamage(float amount) {
        // 0.18.2 uses this method for vacuum (and diving-helmet drowning) damage; only scale the final hit.
        return amount * TweaksConfig.environmentDamageMultiplier();
    }
}
