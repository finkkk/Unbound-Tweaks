package io.github.finkkk.unboundtweaks.mixin.client.vivecraft;

import me.moltea.unbound.client.flight.FlightCamera;
import me.moltea.unbound.entity.RocketEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = FlightCamera.class, remap = false)
interface FlightCameraInvoker {
    @Invoker("of")
    static FlightCamera.Shot unboundtweaks$exteriorShot(RocketEntity rocket, float partialTick) {
        throw new AssertionError();
    }
}
