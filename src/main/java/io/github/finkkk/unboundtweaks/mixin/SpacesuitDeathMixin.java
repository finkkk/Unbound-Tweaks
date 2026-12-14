package io.github.finkkk.unboundtweaks.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import me.moltea.unbound.life.SuitLayer;
import me.moltea.unbound.life.SuitWearer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SuitLayer.class, remap = false)
abstract class SpacesuitDeathMixin {
    @Unique
    private static final String UNBOUNDTWEAKS$RETAINED_SUIT = "unboundtweaks:retained_suit";

    @Inject(method = "drop", at = @At("HEAD"), cancellable = true)
    private static void unboundtweaks$retainSuit(Player player, ServerLevel level, CallbackInfo ci) {
        if (!(player instanceof ServerPlayer)) {
            return;
        }
        var data = player.getPersistentData();
        if (TweaksConfig.keepSpacesuitOnDeath() && SuitLayer.any(player)) {
            // Save the death-time decision alongside Unbound's suit slots for reconnects before respawn.
            data.putBoolean(UNBOUNDTWEAKS$RETAINED_SUIT, true);
            ci.cancel();
        } else {
            data.remove(UNBOUNDTWEAKS$RETAINED_SUIT);
        }
    }

    @WrapMethod(method = "restore")
    private static void unboundtweaks$restoreRetainedSuit(ServerPlayer player, ServerPlayer original, boolean alive,
                                                         Operation<Void> restore) {
        var data = original.getPersistentData();
        boolean retained = player != original && data.getBoolean(UNBOUNDTWEAKS$RETAINED_SUIT);
        // Unbound's restore flag governs suit slots only. Use its existing slot transfer and synchronization.
        restore.call(player, original, alive || retained);
        if (retained) {
            ((SuitWearer) original).unbound$suit().clear();
            data.remove(UNBOUNDTWEAKS$RETAINED_SUIT);
        }
    }
}
