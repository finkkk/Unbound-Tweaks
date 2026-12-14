package io.github.finkkk.unboundtweaks.mixin.client.vivecraft;

import io.github.finkkk.unboundtweaks.client.VivecraftCompat;
import io.github.finkkk.unboundtweaks.client.VivecraftTelescope;
import me.moltea.unbound.client.observe.SkyView;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SkyView.class, remap = false)
abstract class SkyViewMixin {
    @Shadow @Final private Matrix4f matrix;
    @Shadow @Final private Vector3f aim;
    @Shadow @Final private Vector3f left;
    @Shadow @Final private Vector3f up;
    @Shadow @Final private float screenWidth;
    @Shadow @Final private float screenHeight;
    @Shadow @Final @Mutable private float spreadX;
    @Shadow @Final @Mutable private float spreadY;
    @Shadow @Final @Mutable private float pixelsPerDegree;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void unboundtweaks$buildStereoSkyFromHeadCenter(CallbackInfo ci) {
        if (!VivecraftTelescope.active() || !VivecraftCompat.isFirstPersonPass()) {
            return;
        }
        var rotation = VivecraftCompat.headRotation();
        if (rotation == null || screenWidth <= 0.0F || screenHeight <= 0.0F) {
            return;
        }
        // The mesh project's inverse assumes a symmetric lens. Apply the asymmetric eye projection only when drawing it.
        float aspect = screenWidth / screenHeight;
        float fov = 110.0F * Mth.DEG_TO_RAD;
        aim.set(0.0F, 0.0F, -1.0F).rotate(rotation);
        left.set(-1.0F, 0.0F, 0.0F).rotate(rotation);
        up.set(0.0F, 1.0F, 0.0F).rotate(rotation);
        matrix.setPerspective(fov, aspect, 0.05F, 512.0F).rotate(rotation.conjugate(new Quaternionf()));
        spreadY = (float) (1.0 / Math.tan(fov * 0.5));
        spreadX = spreadY / aspect;
        pixelsPerDegree = screenHeight * 0.5F * spreadY * Mth.DEG_TO_RAD;
    }
}
