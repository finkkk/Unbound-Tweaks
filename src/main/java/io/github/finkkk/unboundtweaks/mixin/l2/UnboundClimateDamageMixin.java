package io.github.finkkk.unboundtweaks.mixin.l2;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.finkkk.unboundtweaks.compat.L2EnvironmentCompat;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "me.moltea.unbound.life.Climate", remap = false)
abstract class UnboundClimateDamageMixin {
    @WrapOperation(method = "tick", require = 0, at = @At(value = "INVOKE",
            target = "Lme/moltea/unbound/mc/world/Damage;hurt(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private static boolean unboundtweaks$markClimateDamage(Entity target, ServerLevel level, DamageSource source,
                                                            float amount, Operation<Boolean> original) {
        // Unbound uses the same damage type as vanilla powder snow for atmospheric freezing.
        return L2EnvironmentCompat.applyClimateDamage(source, () -> original.call(target, level, source, amount));
    }
}
