package io.github.finkkk.unboundtweaks.mixin.sable;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.finkkk.unboundtweaks.space.physics.SablePlayerMoveGuard;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class SablePlayerMoveGuardMixin {
    @Shadow public ServerPlayer player;
    @Shadow private double firstGoodX;
    @Shadow private double firstGoodY;
    @Shadow private double firstGoodZ;

    @ModifyExpressionValue(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;isSingleplayerOwner()Z"))
    private boolean unboundTweaks$rejectStalePlotMove(boolean exempt, @Local(argsOnly = true) ServerboundMovePlayerPacket packet) {
        return exempt && SablePlayerMoveGuard.keepExemption(player, packet.getX(player.getX()) - firstGoodX,
                packet.getY(player.getY()) - firstGoodY, packet.getZ(player.getZ()) - firstGoodZ);
    }
}
