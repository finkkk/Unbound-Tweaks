package io.github.finkkk.unboundtweaks.mixin.flan;

import io.github.finkkk.unboundtweaks.TweaksConfig;
import me.moltea.unbound.space.ShipEntity;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "io.github.flemmli97.flan.event.EntityInteractEvents", remap = false)
abstract class FlanEntityInteractMixin {
    @Inject(method = "useAtEntity", at = @At("HEAD"), cancellable = true, require = 0)
    private static void unboundtweaks$allowShipUseAt(Player player, Level level, InteractionHand hand, Entity target,
                                                   EntityHitResult hit, CallbackInfoReturnable<InteractionResult> cir) {
        unboundtweaks$passShipInteraction(target, cir);
    }

    @Inject(method = "useEntity", at = @At("HEAD"), cancellable = true, require = 0)
    private static void unboundtweaks$allowShipUse(Player player, Level level, InteractionHand hand, Entity target,
                                                 CallbackInfoReturnable<InteractionResult> cir) {
        unboundtweaks$passShipInteraction(target, cir);
    }

    @Unique
    private static void unboundtweaks$passShipInteraction(Entity target, CallbackInfoReturnable<InteractionResult> cir) {
        if (TweaksConfig.flanAllowShipInteraction() && target instanceof ShipEntity) {
            // PASS tells Flan's NeoForge listener to leave the interaction to the game.
            cir.setReturnValue(InteractionResult.PASS);
        }
    }
}
