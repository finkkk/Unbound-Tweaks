package io.github.finkkk.unboundtweaks.mixin.client.vivecraft;

import io.github.finkkk.unboundtweaks.client.VivecraftTelescope;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "org.vivecraft.client_vr.render.helpers.VREffectsHelper", remap = false)
abstract class VrCrosshairMixin {
    @Inject(method = "shouldRenderCrosshair", at = @At("HEAD"), cancellable = true)
    private static void unboundtweaks$hideControllerCrosshairInTelescope(CallbackInfoReturnable<Boolean> cir) {
        if (VivecraftTelescope.active()) {
            cir.setReturnValue(false);
        }
    }
}
