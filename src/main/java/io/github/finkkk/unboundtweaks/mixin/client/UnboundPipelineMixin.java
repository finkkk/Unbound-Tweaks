package io.github.finkkk.unboundtweaks.mixin.client;

import io.github.finkkk.unboundtweaks.client.IrisBeamCompat;
import io.github.finkkk.unboundtweaks.client.IrisSkyCompat;
import me.moltea.unbound.mc.render.Pipeline;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在 Iris 世界管线已结束的后置阶段，允许 Unbound 使用自己的 {@code sky_tex_color} 与 {@code entity_glow}
 * 核心着色器，避免回退到原版 {@code position_tex_color}（裁剪柔边）或 Iris 的 {@code gbuffers_spidereyes}
 * （禁用混合并写入 G-Buffer）。
 */
@Mixin(value = Pipeline.class, remap = false)
abstract class UnboundPipelineMixin {
    @Shadow
    private static ShaderInstance texColor;

    @Shadow
    private static ShaderInstance glow;

    @Inject(method = "texColor", at = @At("RETURN"), cancellable = true)
    private static void unboundTweaks$useSoftSkyShaderOverWorld(CallbackInfoReturnable<ShaderInstance> cir) {
        if (IrisSkyCompat.inOverWorldPass() && texColor != null) {
            cir.setReturnValue(texColor);
        }
    }

    @Inject(method = "glow", at = @At("RETURN"), cancellable = true)
    private static void unboundTweaks$useNativeGlowShaderOverWorld(CallbackInfoReturnable<ShaderInstance> cir) {
        if ((IrisSkyCompat.inOverWorldPass() || IrisBeamCompat.inBeamPass()) && glow != null) {
            cir.setReturnValue(glow);
        }
    }
}
