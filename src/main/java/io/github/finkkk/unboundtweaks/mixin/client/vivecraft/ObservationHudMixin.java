package io.github.finkkk.unboundtweaks.mixin.client.vivecraft;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.finkkk.unboundtweaks.client.VivecraftTelescope;
import me.moltea.unbound.client.observe.ObservationHud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ObservationHud.class, remap = false)
abstract class ObservationHudMixin {
    @WrapOperation(method = "draw()V", at = @At(value = "INVOKE",
            target = "Lme/moltea/unbound/client/observe/SkyCanvas;alive()Z"))
    private boolean unboundtweaks$skipFlatSkyInVrHud(Operation<Boolean> original) {
        return VivecraftTelescope.active() || original.call();
    }

    @Inject(method = "drawReticle", at = @At("HEAD"), cancellable = true)
    private void unboundtweaks$useHeadsetReticle(float presence, boolean pointed, CallbackInfo ci) {
        if (VivecraftTelescope.active()) {
            ci.cancel();
        }
    }
}
