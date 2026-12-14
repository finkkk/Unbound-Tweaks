package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.TweaksConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(targets = "me.moltea.unbound.life.Climate", remap = false)
abstract class ClimateDamageMixin {
    @ModifyArg(method = {"tick", "corrode"}, index = 3, require = 0, at = @At(value = "INVOKE",
            target = "Lme/moltea/unbound/mc/world/Damage;hurt(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private static float unboundtweaks$scaleClimateDamage(float amount) {
        // Both temperature and acid checks have already considered suit protection.
        return amount * TweaksConfig.environmentDamageMultiplier();
    }
}
