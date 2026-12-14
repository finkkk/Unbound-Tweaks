package io.github.finkkk.unboundtweaks.mixin.client.vivecraft;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.finkkk.unboundtweaks.client.VivecraftCompat;
import io.github.finkkk.unboundtweaks.client.VivecraftTelescope;
import me.moltea.unbound.client.observe.Observation;
import me.moltea.unbound.client.observe.SkyCanvas;
import me.moltea.unbound.mc.render.DrawPass;
import me.moltea.unbound.mc.render.Pipeline;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SkyCanvas.class, remap = false)
abstract class SkyCanvasMixin {
    @Inject(method = {"prepare", "draw"}, at = @At("HEAD"), cancellable = true)
    private static void unboundtweaks$drawVrSkyAfterTheWorld(CallbackInfo ci) {
        if (VivecraftTelescope.active()) {
            ci.cancel();
        }
    }

    @Inject(method = "drawOver", at = @At("HEAD"), cancellable = true)
    private static void unboundtweaks$skipExternalVrCameras(CallbackInfo ci) {
        if (VivecraftTelescope.active() && !VivecraftCompat.isFirstPersonPass()) {
            ci.cancel();
        }
    }

    @WrapOperation(method = "drawOver", at = @At(value = "INVOKE",
            target = "Lme/moltea/unbound/client/observe/SkyCanvas;behind(Lme/moltea/unbound/client/observe/Observation;)Z"))
    private static boolean unboundtweaks$drawAcrossTheEyeTarget(Observation observation, Operation<Boolean> original) {
        return !VivecraftTelescope.active() && original.call(observation);
    }

    @WrapOperation(method = "drawOver", at = @At(value = "INVOKE",
            target = "Lme/moltea/unbound/client/observe/Observation;covering()Z"))
    private static boolean unboundtweaks$useWholeEyeTarget(Observation observation, Operation<Boolean> original) {
        return VivecraftTelescope.active() || original.call(observation);
    }

    @ModifyVariable(method = "drawOver", at = @At("HEAD"), argsOnly = true)
    private static Matrix4f unboundtweaks$useTrackedEyeRotation(Matrix4f original) {
        if (!VivecraftTelescope.active() || !VivecraftCompat.isFirstPersonPass()) {
            return original;
        }
        var view = VivecraftCompat.eyeViewRotation();
        float zoom = VivecraftTelescope.magnification();
        return view == null ? original : view.scaleLocal(zoom, zoom, 1.0F);
    }

    @Inject(method = "render(Lme/moltea/unbound/client/observe/Observation;Lme/moltea/unbound/mc/render/DrawPass;"
            + "Lnet/minecraft/client/renderer/texture/TextureAtlas;Lorg/joml/Matrix4f;Lme/moltea/unbound/mc/render/Pipeline;)V",
            at = @At("TAIL"))
    private static void unboundtweaks$drawHeadsetReticle(Observation observation, DrawPass pass, TextureAtlas atlas,
                                                       Matrix4f view, Pipeline pipeline, CallbackInfo ci) {
        VivecraftTelescope.drawReticle(observation, pass, atlas, view);
    }

    @Inject(method = "close", at = @At("TAIL"))
    private static void unboundtweaks$closeHeadsetReticle(CallbackInfo ci) {
        VivecraftTelescope.closeReticle();
    }
}
