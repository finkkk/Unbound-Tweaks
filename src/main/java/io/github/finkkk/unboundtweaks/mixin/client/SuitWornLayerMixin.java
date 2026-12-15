package io.github.finkkk.unboundtweaks.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.finkkk.unboundtweaks.client.ClientTweaksConfig;
import io.github.finkkk.unboundtweaks.client.VivecraftCompat;
import me.moltea.unbound.client.render.SuitWornLayer;
import me.moltea.unbound.client.suit.SuitPreview;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SuitWornLayer.class, remap = false)
abstract class SuitWornLayerMixin {
    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;"
            + "ILnet/minecraft/client/player/AbstractClientPlayer;FFFFFF)V", at = @At("HEAD"), cancellable = true)
    private void unboundtweaks$hideSpacesuit(PoseStack pose, MultiBufferSource buffers, int light,
                                            AbstractClientPlayer player, float limbSwing, float limbSwingAmount,
                                            float partialTick, float age, float headYaw, float headPitch, CallbackInfo ci) {
        if (!SuitPreview.active(player) && (!ClientTweaksConfig.options().renderSpacesuits()
                || (player == Minecraft.getInstance().player && VivecraftCompat.isActive()))) {
            ci.cancel();
        }
    }
}
