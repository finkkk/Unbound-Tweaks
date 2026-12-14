package io.github.finkkk.unboundtweaks.mixin.client.vivecraft;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.finkkk.unboundtweaks.client.VivecraftTelescope;
import io.github.finkkk.unboundtweaks.client.VivecraftCompat;
import me.moltea.unbound.client.observe.Observation;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = Observation.class, remap = false)
abstract class ObservationMixin {
    @WrapOperation(method = "frame", at = @At(value = "INVOKE",
            target = "Lme/moltea/unbound/client/observe/Observation;turning()Z"))
    private boolean unboundtweaks$keepVrPlayerOrientation(Observation observation, Operation<Boolean> original) {
        return !VivecraftTelescope.active() && original.call(observation);
    }

    @WrapOperation(method = "frame", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;getViewVector(F)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 unboundtweaks$aimWithHeadset(LocalPlayer player, float partialTick, Operation<Vec3> original) {
        var direction = VivecraftTelescope.active() ? VivecraftCompat.headDirection() : null;
        return direction == null ? original.call(player, partialTick) : direction;
    }
}
