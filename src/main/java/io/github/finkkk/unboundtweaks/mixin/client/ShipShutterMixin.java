package io.github.finkkk.unboundtweaks.mixin.client;

import io.github.finkkk.unboundtweaks.client.ClientPhysicsFlight;
import me.moltea.unbound.client.space.ShipShutter;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ShipShutter.class, remap = false)
abstract class ShipShutterMixin {
    @Shadow private static Component routeFrom;
    @Shadow private static Component routeTo;
    @Shadow private static int accent;
    @Shadow private static boolean crossing;

    @Inject(method = "begin", at = @At("RETURN"))
    private static void unboundtweaks$physicalRoute(Component caption, Component route, CallbackInfo ci) {
        var presentation = ClientPhysicsFlight.starting();
        if (presentation != null) {
            routeFrom = presentation.from();
            routeTo = presentation.to();
            accent = presentation.accent();
            crossing = true;
        }
    }

    @Inject(method = "loading", at = @At("HEAD"), cancellable = true)
    private static void unboundtweaks$receivingTerrain(CallbackInfoReturnable<Boolean> cir) {
        if (ClientPhysicsFlight.receivingTerrain()) {
            cir.setReturnValue(true);
        }
    }
}
