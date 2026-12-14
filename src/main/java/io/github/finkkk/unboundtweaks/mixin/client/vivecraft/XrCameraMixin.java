package io.github.finkkk.unboundtweaks.mixin.client.vivecraft;

import io.github.finkkk.unboundtweaks.client.VivecraftCompat;
import io.github.finkkk.unboundtweaks.client.VivecraftTelescope;
import me.moltea.unbound.client.CameraHooks;
import me.moltea.unbound.client.observe.Observation;
import me.moltea.unbound.entity.RocketEntity;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "org.vivecraft.client_vr.render.XRCamera", remap = false)
abstract class XrCameraMixin {
    @Inject(method = "setup", at = @At("TAIL"))
    private void unboundtweaks$onVrEye(BlockGetter level, Entity entity, boolean detached, boolean reverse,
                                       float partialTick, CallbackInfo ci) {
        if (entity == null || entity != Minecraft.getInstance().player || !VivecraftCompat.isFirstPersonPass()) {
            return;
        }
        if (VivecraftTelescope.active() && VivecraftCompat.isFirstRenderPass()) {
            Observation.current().frame(partialTick);
        }
        if (entity.getVehicle() instanceof RocketEntity rocket && rocket.level() == level && !rocket.isRemoved()) {
            switch (rocket.phase()) {
                case COUNTDOWN, ASCENT, DEPARTING -> unboundtweaks$moveOutsideRocket(rocket, partialTick);
                default -> { }
            }
        }
    }

    private void unboundtweaks$moveOutsideRocket(RocketEntity rocket, float partialTick) {
        var head = VivecraftCompat.headPosition();
        if (head == null) {
            return;
        }
        var camera = (Camera) (Object) this;
        var eyeOffset = camera.getPosition().subtract(head);
        var shot = FlightCameraInvoker.unboundtweaks$exteriorShot(rocket, partialTick);
        // Apply the cutscene position while retaining the tracked rotation and separation of the eyes.
        ((CameraHooks.Rig) camera).unbound$place(shot.position().add(eyeOffset));
    }
}
