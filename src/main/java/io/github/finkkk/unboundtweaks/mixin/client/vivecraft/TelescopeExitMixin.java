package io.github.finkkk.unboundtweaks.mixin.client.vivecraft;

import io.github.finkkk.unboundtweaks.client.VivecraftTelescope;
import me.moltea.unbound.client.observe.Observation;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class TelescopeExitMixin {
    @Inject(method = "pauseGame", at = @At("HEAD"), cancellable = true)
    private void unboundtweaks$leaveVrTelescope(boolean pauseOnly, CallbackInfo ci) {
        if (VivecraftTelescope.active() && Minecraft.getInstance().screen == null) {
            Observation.current().leave();
            ci.cancel();
        }
    }
}
