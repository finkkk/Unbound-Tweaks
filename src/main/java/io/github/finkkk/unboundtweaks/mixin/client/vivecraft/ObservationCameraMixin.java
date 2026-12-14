package io.github.finkkk.unboundtweaks.mixin.client.vivecraft;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.finkkk.unboundtweaks.client.VivecraftTelescope;
import me.moltea.unbound.client.CameraHooks;
import me.moltea.unbound.client.observe.Observation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = CameraHooks.class, remap = false)
abstract class ObservationCameraMixin {
    @WrapWithCondition(method = "frame", at = @At(value = "INVOKE",
            target = "Lme/moltea/unbound/client/observe/Observation;frame(F)V"))
    private static boolean unboundtweaks$letVrCameraAdvanceObservation(Observation observation, float partialTick) {
        return !VivecraftTelescope.active();
    }

    @WrapOperation(method = "fov", at = @At(value = "INVOKE",
            target = "Lme/moltea/unbound/client/observe/Observation;fieldOfView(F)F"))
    private static float unboundtweaks$keepWorldFieldOfView(Observation observation, float fov, Operation<Float> original) {
        return VivecraftTelescope.active() ? fov : original.call(observation, fov);
    }
}
