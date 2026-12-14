package io.github.finkkk.unboundtweaks.mixin.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import io.github.finkkk.unboundtweaks.client.ClientTweaksConfig;
import me.moltea.unbound.client.space.EmitterSky;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 为 Unbound 空间站发射台的远景冲天光柱（{@link EmitterSky}）提供客户端开关与最大渲染距离控制。
 * <p>
 * Unbound 原版会通过 {@code EmitterSky#threads} 与 {@code EmitterSky#launches} 在最远 4000 格（远超区块视距）
 * 渲染地表发射台的远景冲天光柱。本 Mixin 仅控制地表超视距远景层（{@code overMesh} / {@code drawOver}），
 * 不影响正常视距内由 {@code OrbitalHeartRenderer} 与 {@code EmitterStage} 渲染的常规近景光柱，也不影响
 * 太空视角下从星球表面看到的轨道光柱（{@code EmitterSky#space}）。
 */
@Mixin(value = EmitterSky.class, remap = false)
abstract class UnboundEmitterSkyMixin {
    @Shadow
    private static long builtTick;

    @Unique
    private static int unboundTweaks$lastConfigRevision = Integer.MIN_VALUE;

    @Inject(method = "prepare(Lnet/minecraft/client/multiplayer/ClientLevel;)V", at = @At("HEAD"))
    private static void unboundTweaks$invalidateOnConfigChange(ClientLevel level, CallbackInfo ci) {
        int current = ClientTweaksConfig.revision();
        if (current != unboundTweaks$lastConfigRevision) {
            unboundTweaks$lastConfigRevision = current;
            builtTick = Long.MIN_VALUE;
        }
    }

    @Inject(method = "drawOver(Lcom/mojang/blaze3d/pipeline/RenderTarget;Lorg/joml/Matrix4f;)V",
            at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$skipDistantDrawOver(RenderTarget target, Matrix4f modelView, CallbackInfo ci) {
        if (!ClientTweaksConfig.options().distantEmitterBeam()) {
            ci.cancel();
        }
    }

    @Inject(method = "launches(Lme/moltea/unbound/client/space/SkyMesh;Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/client/Camera;FI)V",
            at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$skipDistantLaunches(
            @Coerce Object mesh, ClientLevel level, Camera camera, float partialTick, int pass, CallbackInfo ci) {
        if (!ClientTweaksConfig.options().distantEmitterBeam()) {
            ci.cancel();
        }
    }

    @Inject(method = "threads(Lme/moltea/unbound/client/space/SkyMesh;Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/client/Camera;FI)V",
            at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$skipDistantThreads(
            @Coerce Object mesh, ClientLevel level, Camera camera, float partialTick, int pass, CallbackInfo ci) {
        if (!ClientTweaksConfig.options().distantEmitterBeam()) {
            ci.cancel();
        }
    }

    @Inject(method = "column(Lme/moltea/unbound/client/space/SkyMesh;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/core/BlockPos;IFDFIFZ)V",
            at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$limitDistantColumnRange(
            @Coerce Object mesh, Vec3 eye, BlockPos pos, int colour, float alpha, double width,
            float height, int pass, float daylight, boolean launch, CallbackInfo ci) {
        if (unboundTweaks$isBeyondConfiguredRange(eye, pos.getX() + 0.5, pos.getZ() + 0.5)) {
            ci.cancel();
        }
    }

    @Inject(method = "glow(Lme/moltea/unbound/client/space/SkyMesh;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;DDIF)V",
            at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$limitDistantLaunchGlowRange(
            @Coerce Object mesh, Vec3 eye, Vec3 target, double radius, double maxAngle,
            int colour, float alpha, CallbackInfo ci) {
        if (unboundTweaks$isBeyondConfiguredRange(eye, target.x, target.z)) {
            ci.cancel();
        }
    }

    @Unique
    private static boolean unboundTweaks$isBeyondConfiguredRange(Vec3 eye, double targetX, double targetZ) {
        var options = ClientTweaksConfig.options();
        if (!options.distantEmitterBeam()) {
            return true;
        }
        int configured = options.distantEmitterBeamRange();
        double maxRange = configured > 0
                ? configured
                : Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0;
        double dx = targetX - eye.x;
        double dz = targetZ - eye.z;
        return dx * dx + dz * dz > maxRange * maxRange;
    }
}
