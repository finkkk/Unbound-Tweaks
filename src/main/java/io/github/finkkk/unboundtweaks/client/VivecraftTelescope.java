package io.github.finkkk.unboundtweaks.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import me.moltea.unbound.ModCommon;
import me.moltea.unbound.client.observe.Observation;
import me.moltea.unbound.mc.render.DrawPass;
import me.moltea.unbound.mc.render.MeshBuffer;
import me.moltea.unbound.mc.render.MeshFormat;
import me.moltea.unbound.mc.render.Sampling;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.joml.Matrix4f;

public final class VivecraftTelescope {
    private static final float RETICLE_DISTANCE = 80.0F;
    private static TextureAtlasSprite reticleSprite;
    private static MeshBuffer reticle;

    private VivecraftTelescope() {}

    public static boolean active() {
        return Observation.active() && ClientTweaksConfig.options().vivecraftTelescopeCompat()
                && VivecraftCompat.isActive();
    }

    public static float magnification() {
        var observation = Observation.current();
        return observation == null ? 1.0F : (float) (Math.tan(Math.toRadians(35.0))
                / Math.tan(Math.toRadians(observation.fieldOfView(70.0F) * 0.5)));
    }

    public static void drawReticle(Observation observation, DrawPass pass, TextureAtlas atlas, Matrix4f skyView) {
        if (!active() || !VivecraftCompat.isFirstPersonPass() || !observation.open()
                || Minecraft.getInstance().screen != null) {
            return;
        }
        var rotation = VivecraftCompat.headRotation();
        if (rotation == null) {
            return;
        }
        var sprite = atlas.getSprite(ModCommon.id("canvas"));
        if (reticle == null || sprite != reticleSprite) {
            closeReticle();
            reticle = buildReticle(sprite);
            reticleSprite = sprite;
        }

        // Project the same direction Unbound uses to pick stars through the current eye's lens.
        var aim = observation.aim();
        float size = 1.0F / magnification();
        var modelView = new Matrix4f(skyView).translate(aim.x * RETICLE_DISTANCE, aim.y * RETICLE_DISTANCE,
                aim.z * RETICLE_DISTANCE).rotate(rotation).scale(size, size, 1.0F);
        pass.transform(modelView);
        pass.texture(atlas, Sampling.NEAREST);
        pass.draw(reticle);
    }

    public static void closeReticle() {
        if (reticle != null) {
            reticle.close();
            reticle = null;
            reticleSprite = null;
        }
    }

    private static MeshBuffer buildReticle(TextureAtlasSprite sprite) {
        float u = (sprite.getU0() + sprite.getU1()) * 0.5F;
        float v = (sprite.getV0() + sprite.getV1()) * 0.5F;
        try (var bytes = new ByteBufferBuilder(1024)) {
            var mesh = MeshBuffer.begin(bytes, MeshFormat.POSITION_TEX_COLOR);
            reticleArms(mesh, u, v, 0.20F, 0.38F, 1.50F, 0xFF181818);
            reticleArms(mesh, u, v, 0.09F, 0.49F, 1.39F, 0xFFFFFFFF);
            try (var data = mesh.buildOrThrow()) {
                return MeshBuffer.of("VR telescope reticle", data);
            }
        }
    }

    private static void reticleArms(BufferBuilder mesh, float u, float v, float halfWidth, float gap, float radius, int color) {
        reticleQuad(mesh, u, v, -radius, -halfWidth, -gap, halfWidth, color);
        reticleQuad(mesh, u, v, gap, -halfWidth, radius, halfWidth, color);
        reticleQuad(mesh, u, v, -halfWidth, gap, halfWidth, radius, color);
        reticleQuad(mesh, u, v, -halfWidth, -radius, halfWidth, -gap, color);
    }

    private static void reticleQuad(BufferBuilder mesh, float u, float v, float x0, float y0, float x1, float y1, int color) {
        mesh.addVertex(x0, y0, 0.0F).setUv(u, v).setColor(color);
        mesh.addVertex(x1, y0, 0.0F).setUv(u, v).setColor(color);
        mesh.addVertex(x1, y1, 0.0F).setUv(u, v).setColor(color);
        mesh.addVertex(x0, y1, 0.0F).setUv(u, v).setColor(color);
    }
}
