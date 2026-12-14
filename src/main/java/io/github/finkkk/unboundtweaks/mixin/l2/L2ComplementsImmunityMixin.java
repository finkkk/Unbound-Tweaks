package io.github.finkkk.unboundtweaks.mixin.l2;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.finkkk.unboundtweaks.compat.L2EnvironmentCompat;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "dev.xkmc.l2complements.events.MagicEventHandler", remap = false)
abstract class L2ComplementsImmunityMixin {
    @WrapOperation(method = "onLivingAttack", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/damagesource/DamageSource;is(Lnet/minecraft/tags/TagKey;)Z"))
    private static boolean unboundtweaks$allowUnboundHazard(DamageSource source, TagKey<DamageType> tag,
                                                           Operation<Boolean> original) {
        return L2EnvironmentCompat.bypassesL2Immunity(source, tag) || original.call(source, tag);
    }
}
