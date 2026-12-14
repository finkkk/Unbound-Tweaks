package io.github.finkkk.unboundtweaks.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.space.StationBuildGuard;
import io.github.finkkk.unboundtweaks.space.StationBuildGuard.BoundaryFlash;
import io.github.finkkk.unboundtweaks.space.StationBuildGuard.BoundsSync;
import java.util.Collection;
import me.moltea.unbound.api.space.Space;
import me.moltea.unbound.space.station.own.OwnStation;
import me.moltea.unbound.space.station.own.OwnStations;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * 空间站正方体建造边界的纯视觉虚影渲染器（绝对无任何碰撞箱）。
 * <p>
 * 显示策略：
 * <ul>
 *   <li><b>默认关闭</b>：平时不渲染任何结界虚影，零视野干扰；</li>
 *   <li><b>客户端指令开关</b>：任意玩家可随时执行 {@code /stationboundary [on|off]} 切换，开启后在空间站附近全程完整显示 6 面结界；</li>
 *   <li><b>越界建造闪显</b>：即使开关处于关闭状态，当玩家试图在边界外放置方块被拦截时，会在对应边界平面围绕尝试建造点短暂闪显约 2.5 秒红色能量结界并柔和淡出。</li>
 * </ul>
 */
final class StationBoundaryRenderer {
    private static final ResourceLocation FORCEFIELD_TEXTURE =
            ResourceLocation.withDefaultNamespace("textures/misc/forcefield.png");
    private static final int FULL_BRIGHT = 15728880;
    private static final double SURFACE_EPSILON = 0.015;
    /** 指令常驻显示模式下，允许显示的玩家距空间站边界最大距离（格）。 */
    private static final double ALWAYS_SHOW_RANGE = 256.0;
    /** 越界尝试放置时触发的临时红光闪显持续时长（毫秒）。 */
    private static final long FLASH_DURATION_MS = 2500L;
    /** 越界闪显时的局部光斑半径（格）。 */
    private static final double FLASH_PATCH_RADIUS = 14.0;
    private static final double FLASH_TILE_SIZE = 2.0;

    private static volatile BoundsSync syncedBounds;
    /** 视觉结界常驻显示开关：默认关闭，通过客户端指令 /stationboundary [on|off] 切换。 */
    private static volatile boolean alwaysShow;
    private static volatile ActiveFlash activeFlash;

    private StationBoundaryRenderer() {}

    static void install() {
        StationBuildGuard.installClientHandlers(
                packet -> syncedBounds = packet,
                StationBoundaryRenderer::onBoundaryFlash
        );
        NeoForge.EVENT_BUS.addListener(StationBoundaryRenderer::onRegisterClientCommands);
        NeoForge.EVENT_BUS.addListener(StationBoundaryRenderer::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(StationBoundaryRenderer::onClientLogout);
    }

    private static void onBoundaryFlash(BoundaryFlash packet) {
        if (packet != null && !packet.stationId().isEmpty()) {
            activeFlash = new ActiveFlash(packet.stationId(), packet.deniedPos(), Util.getMillis() + FLASH_DURATION_MS);
        }
    }

    private static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        syncedBounds = null;
        alwaysShow = false;
        activeFlash = null;
    }

    private static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("stationboundary")
                .executes(ctx -> setAlwaysShow(ctx.getSource(), !alwaysShow))
                .then(Commands.literal("on").executes(ctx -> setAlwaysShow(ctx.getSource(), true)))
                .then(Commands.literal("off").executes(ctx -> setAlwaysShow(ctx.getSource(), false))));
    }

    private static int setAlwaysShow(net.minecraft.commands.CommandSourceStack source, boolean enabled) {
        alwaysShow = enabled;
        Component state = Component.translatable(enabled
                ? "unboundtweaks.ships.command.state_on"
                : "unboundtweaks.ships.command.state_off");
        source.sendSuccess(() -> Component.translatable("unboundtweaks.station_bounds.visual_toggle", state)
                .withStyle(enabled ? ChatFormatting.AQUA : ChatFormatting.GRAY), false);
        return 1;
    }

    private static boolean isLimitEnabled() {
        BoundsSync synced = syncedBounds;
        return synced != null ? synced.enabled() : TweaksConfig.options().stationBuildLimitEnabled();
    }

    private static int radius() {
        BoundsSync synced = syncedBounds;
        return synced != null ? synced.radius() : TweaksConfig.options().stationBuildRadius();
    }

    private static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        if (!isLimitEnabled()) {
            return;
        }
        long now = Util.getMillis();
        ActiveFlash flash = activeFlash;
        if (flash != null && now >= flash.expiresAtMs()) {
            activeFlash = null;
            flash = null;
        }
        boolean showAll = alwaysShow;
        if (!showAll && flash == null) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || !Space.isSpace(level) || OwnStations.none()) {
            return;
        }
        Collection<OwnStation> stations = OwnStations.known();
        if (stations == null || stations.isEmpty()) {
            return;
        }

        Vec3 cam = event.getCamera().getPosition();
        int curRadius = radius();

        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        float scroll = (float) ((now % 4000L) / 4000.0);
        RenderType renderType = RenderType.energySwirl(FORCEFIELD_TEXTURE, scroll, scroll * 0.5F);
        VertexConsumer consumer = null;
        PoseStack.Pose pose = null;

        for (OwnStation station : stations) {
            if (!StationBuildGuard.stationInDimension(station, level.dimension())) {
                continue;
            }
            boolean isFlashStation = flash != null && flash.stationId().equals(station.id());
            if (!showAll && !isFlashStation) {
                continue;
            }

            AABB box = StationBuildGuard.computeAllowedBox(level, station, curRadius);
            if (showAll) {
                if (cam.x < box.minX - ALWAYS_SHOW_RANGE || cam.x > box.maxX + ALWAYS_SHOW_RANGE
                        || cam.y < box.minY - ALWAYS_SHOW_RANGE || cam.y > box.maxY + ALWAYS_SHOW_RANGE
                        || cam.z < box.minZ - ALWAYS_SHOW_RANGE || cam.z > box.maxZ + ALWAYS_SHOW_RANGE) {
                    if (!isFlashStation) {
                        continue;
                    }
                } else {
                    if (consumer == null) {
                        poseStack.pushPose();
                        pose = poseStack.last();
                        consumer = buffers.getBuffer(renderType);
                    }
                    // 常驻开启模式：完整清晰渲染整个方方正正 6 面结界（青蓝色），纯视觉无任何碰撞。
                    renderFullBox(pose, consumer, cam, box, 0.22F, 0.85F, 1.00F, 0.42F);
                }
            }

            if (isFlashStation) {
                float progress = (float) (flash.expiresAtMs() - now) / (float) FLASH_DURATION_MS;
                float flashAlpha = smoothstep(progress) * 0.82F;
                if (flashAlpha > 0.01F) {
                    if (consumer == null) {
                        poseStack.pushPose();
                        pose = poseStack.last();
                        consumer = buffers.getBuffer(renderType);
                    }
                    Vec3 focus = Vec3.atCenterOf(flash.deniedPos());
                    renderFlashFaces(pose, consumer, cam, box, focus, flashAlpha, 1.00F, 0.34F, 0.28F);
                }
            }
        }

        if (consumer != null) {
            poseStack.popPose();
            buffers.endBatch(renderType);
        }
    }

    /**
     * 指令开启常驻显示时，渲染完整的 6 面正方体结界（每个面 1 个大双面四边形，GPU 极轻量化）。
     */
    private static void renderFullBox(PoseStack.Pose pose, VertexConsumer consumer, Vec3 cam, AABB box,
                                      float r, float g, float b, float strength) {
        float x0 = (float) (box.minX - SURFACE_EPSILON - cam.x);
        float x1 = (float) (box.maxX + SURFACE_EPSILON - cam.x);
        float y0 = (float) (box.minY - SURFACE_EPSILON - cam.y);
        float y1 = (float) (box.maxY + SURFACE_EPSILON - cam.y);
        float z0 = (float) (box.minZ - SURFACE_EPSILON - cam.z);
        float z1 = (float) (box.maxZ + SURFACE_EPSILON - cam.z);

        float spanX = (float) ((box.maxX - box.minX) * 0.5);
        float spanY = (float) ((box.maxY - box.minY) * 0.5);
        float spanZ = (float) ((box.maxZ - box.minZ) * 0.5);

        // X 两侧竖墙
        emitDoubleSidedQuad(pose, consumer,
                x0, y0, z0, 0, 0, strength,
                x0, y1, z0, 0, spanY, strength,
                x0, y1, z1, spanZ, spanY, strength,
                x0, y0, z1, spanZ, 0, strength, r, g, b);
        emitDoubleSidedQuad(pose, consumer,
                x1, y0, z0, 0, 0, strength,
                x1, y1, z0, 0, spanY, strength,
                x1, y1, z1, spanZ, spanY, strength,
                x1, y0, z1, spanZ, 0, strength, r, g, b);

        // Z 两侧竖墙
        emitDoubleSidedQuad(pose, consumer,
                x0, y0, z0, 0, 0, strength,
                x0, y1, z0, 0, spanY, strength,
                x1, y1, z0, spanX, spanY, strength,
                x1, y0, z0, spanX, 0, strength, r, g, b);
        emitDoubleSidedQuad(pose, consumer,
                x0, y0, z1, 0, 0, strength,
                x0, y1, z1, 0, spanY, strength,
                x1, y1, z1, spanX, spanY, strength,
                x1, y0, z1, spanX, 0, strength, r, g, b);

        // 底面与顶面
        emitDoubleSidedQuad(pose, consumer,
                x0, y0, z0, 0, 0, strength,
                x0, y0, z1, 0, spanZ, strength,
                x1, y0, z1, spanX, spanZ, strength,
                x1, y0, z0, spanX, 0, strength, r, g, b);
        emitDoubleSidedQuad(pose, consumer,
                x0, y1, z0, 0, 0, strength,
                x0, y1, z1, 0, spanZ, strength,
                x1, y1, z1, spanX, spanZ, strength,
                x1, y1, z0, spanX, 0, strength, r, g, b);
    }

    /**
     * 越界放置触发闪显时，在距离越界点最近的边界平面上渲染柔和羽化的红光波纹面。
     */
    private static void renderFlashFaces(PoseStack.Pose pose, VertexConsumer consumer, Vec3 cam, AABB box,
                                         Vec3 focus, float flashAlpha, float r, float g, float b) {
        renderFlashFaceX(pose, consumer, cam, box.minX - SURFACE_EPSILON, box.minY, box.maxY, box.minZ, box.maxZ,
                focus, flashAlpha, r, g, b);
        renderFlashFaceX(pose, consumer, cam, box.maxX + SURFACE_EPSILON, box.minY, box.maxY, box.minZ, box.maxZ,
                focus, flashAlpha, r, g, b);
        renderFlashFaceZ(pose, consumer, cam, box.minZ - SURFACE_EPSILON, box.minX, box.maxX, box.minY, box.maxY,
                focus, flashAlpha, r, g, b);
        renderFlashFaceZ(pose, consumer, cam, box.maxZ + SURFACE_EPSILON, box.minX, box.maxX, box.minY, box.maxY,
                focus, flashAlpha, r, g, b);
        renderFlashFaceY(pose, consumer, cam, box.minY - SURFACE_EPSILON, box.minX, box.maxX, box.minZ, box.maxZ,
                focus, flashAlpha, r, g, b);
        renderFlashFaceY(pose, consumer, cam, box.maxY + SURFACE_EPSILON, box.minX, box.maxX, box.minZ, box.maxZ,
                focus, flashAlpha, r, g, b);
    }

    private static void renderFlashFaceX(PoseStack.Pose pose, VertexConsumer consumer, Vec3 cam,
                                         double planeX, double minY, double maxY, double minZ, double maxZ,
                                         Vec3 focus, float flashAlpha, float r, float g, float b) {
        double perp = Math.abs(focus.x - planeX);
        if (perp >= FLASH_PATCH_RADIUS) {
            return;
        }
        double cy = Mth.clamp(focus.y, minY, maxY);
        double cz = Mth.clamp(focus.z, minZ, maxZ);
        double y0 = Math.max(minY, Math.floor((cy - FLASH_PATCH_RADIUS) / FLASH_TILE_SIZE) * FLASH_TILE_SIZE);
        double y1 = Math.min(maxY, Math.ceil((cy + FLASH_PATCH_RADIUS) / FLASH_TILE_SIZE) * FLASH_TILE_SIZE);
        double z0 = Math.max(minZ, Math.floor((cz - FLASH_PATCH_RADIUS) / FLASH_TILE_SIZE) * FLASH_TILE_SIZE);
        double z1 = Math.min(maxZ, Math.ceil((cz + FLASH_PATCH_RADIUS) / FLASH_TILE_SIZE) * FLASH_TILE_SIZE);
        float fx = (float) (planeX - cam.x);
        for (double y = y0; y < y1; y += FLASH_TILE_SIZE) {
            double ny = Math.min(y + FLASH_TILE_SIZE, y1);
            for (double z = z0; z < z1; z += FLASH_TILE_SIZE) {
                double nz = Math.min(z + FLASH_TILE_SIZE, z1);
                float a00 = flashStrength(planeX, y, z, focus, flashAlpha);
                float a10 = flashStrength(planeX, ny, z, focus, flashAlpha);
                float a11 = flashStrength(planeX, ny, nz, focus, flashAlpha);
                float a01 = flashStrength(planeX, y, nz, focus, flashAlpha);
                if (a00 <= 0.005F && a10 <= 0.005F && a11 <= 0.005F && a01 <= 0.005F) {
                    continue;
                }
                emitDoubleSidedQuad(pose, consumer,
                        fx, (float) (y - cam.y), (float) (z - cam.z), (float) (z * 0.5), (float) (y * 0.5), a00,
                        fx, (float) (ny - cam.y), (float) (z - cam.z), (float) (z * 0.5), (float) (ny * 0.5), a10,
                        fx, (float) (ny - cam.y), (float) (nz - cam.z), (float) (nz * 0.5), (float) (ny * 0.5), a11,
                        fx, (float) (y - cam.y), (float) (nz - cam.z), (float) (nz * 0.5), (float) (y * 0.5), a01,
                        r, g, b);
            }
        }
    }

    private static void renderFlashFaceZ(PoseStack.Pose pose, VertexConsumer consumer, Vec3 cam,
                                         double planeZ, double minX, double maxX, double minY, double maxY,
                                         Vec3 focus, float flashAlpha, float r, float g, float b) {
        double perp = Math.abs(focus.z - planeZ);
        if (perp >= FLASH_PATCH_RADIUS) {
            return;
        }
        double cx = Mth.clamp(focus.x, minX, maxX);
        double cy = Mth.clamp(focus.y, minY, maxY);
        double x0 = Math.max(minX, Math.floor((cx - FLASH_PATCH_RADIUS) / FLASH_TILE_SIZE) * FLASH_TILE_SIZE);
        double x1 = Math.min(maxX, Math.ceil((cx + FLASH_PATCH_RADIUS) / FLASH_TILE_SIZE) * FLASH_TILE_SIZE);
        double y0 = Math.max(minY, Math.floor((cy - FLASH_PATCH_RADIUS) / FLASH_TILE_SIZE) * FLASH_TILE_SIZE);
        double y1 = Math.min(maxY, Math.ceil((cy + FLASH_PATCH_RADIUS) / FLASH_TILE_SIZE) * FLASH_TILE_SIZE);
        float fz = (float) (planeZ - cam.z);
        for (double y = y0; y < y1; y += FLASH_TILE_SIZE) {
            double ny = Math.min(y + FLASH_TILE_SIZE, y1);
            for (double x = x0; x < x1; x += FLASH_TILE_SIZE) {
                double nx = Math.min(x + FLASH_TILE_SIZE, x1);
                float a00 = flashStrength(x, y, planeZ, focus, flashAlpha);
                float a10 = flashStrength(x, ny, planeZ, focus, flashAlpha);
                float a11 = flashStrength(nx, ny, planeZ, focus, flashAlpha);
                float a01 = flashStrength(nx, y, planeZ, focus, flashAlpha);
                if (a00 <= 0.005F && a10 <= 0.005F && a11 <= 0.005F && a01 <= 0.005F) {
                    continue;
                }
                emitDoubleSidedQuad(pose, consumer,
                        (float) (x - cam.x), (float) (y - cam.y), fz, (float) (x * 0.5), (float) (y * 0.5), a00,
                        (float) (x - cam.x), (float) (ny - cam.y), fz, (float) (x * 0.5), (float) (ny * 0.5), a10,
                        (float) (nx - cam.x), (float) (ny - cam.y), fz, (float) (nx * 0.5), (float) (ny * 0.5), a11,
                        (float) (nx - cam.x), (float) (y - cam.y), fz, (float) (nx * 0.5), (float) (y * 0.5), a01,
                        r, g, b);
            }
        }
    }

    private static void renderFlashFaceY(PoseStack.Pose pose, VertexConsumer consumer, Vec3 cam,
                                         double planeY, double minX, double maxX, double minZ, double maxZ,
                                         Vec3 focus, float flashAlpha, float r, float g, float b) {
        double perp = Math.abs(focus.y - planeY);
        if (perp >= FLASH_PATCH_RADIUS) {
            return;
        }
        double cx = Mth.clamp(focus.x, minX, maxX);
        double cz = Mth.clamp(focus.z, minZ, maxZ);
        double x0 = Math.max(minX, Math.floor((cx - FLASH_PATCH_RADIUS) / FLASH_TILE_SIZE) * FLASH_TILE_SIZE);
        double x1 = Math.min(maxX, Math.ceil((cx + FLASH_PATCH_RADIUS) / FLASH_TILE_SIZE) * FLASH_TILE_SIZE);
        double z0 = Math.max(minZ, Math.floor((cz - FLASH_PATCH_RADIUS) / FLASH_TILE_SIZE) * FLASH_TILE_SIZE);
        double z1 = Math.min(maxZ, Math.ceil((cz + FLASH_PATCH_RADIUS) / FLASH_TILE_SIZE) * FLASH_TILE_SIZE);
        float fy = (float) (planeY - cam.y);
        for (double z = z0; z < z1; z += FLASH_TILE_SIZE) {
            double nz = Math.min(z + FLASH_TILE_SIZE, z1);
            for (double x = x0; x < x1; x += FLASH_TILE_SIZE) {
                double nx = Math.min(x + FLASH_TILE_SIZE, x1);
                float a00 = flashStrength(x, planeY, z, focus, flashAlpha);
                float a10 = flashStrength(x, planeY, nz, focus, flashAlpha);
                float a11 = flashStrength(nx, planeY, nz, focus, flashAlpha);
                float a01 = flashStrength(nx, planeY, z, focus, flashAlpha);
                if (a00 <= 0.005F && a10 <= 0.005F && a11 <= 0.005F && a01 <= 0.005F) {
                    continue;
                }
                emitDoubleSidedQuad(pose, consumer,
                        (float) (x - cam.x), fy, (float) (z - cam.z), (float) (x * 0.5), (float) (z * 0.5), a00,
                        (float) (x - cam.x), fy, (float) (nz - cam.z), (float) (x * 0.5), (float) (nz * 0.5), a10,
                        (float) (nx - cam.x), fy, (float) (nz - cam.z), (float) (nx * 0.5), (float) (nz * 0.5), a11,
                        (float) (nx - cam.x), fy, (float) (z - cam.z), (float) (nx * 0.5), (float) (z * 0.5), a01,
                        r, g, b);
            }
        }
    }

    private static float flashStrength(double vx, double vy, double vz, Vec3 focus, float flashAlpha) {
        double dx = vx - focus.x;
        double dy = vy - focus.y;
        double dz = vz - focus.z;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        return smoothstep(1.0F - (float) (dist / FLASH_PATCH_RADIUS)) * flashAlpha;
    }

    private static float smoothstep(float t) {
        float c = Mth.clamp(t, 0.0F, 1.0F);
        return c * c * (3.0F - 2.0F * c);
    }

    private static void emitDoubleSidedQuad(PoseStack.Pose pose, VertexConsumer consumer,
                                            float x0, float y0, float z0, float u0, float v0, float a0,
                                            float x1, float y1, float z1, float u1, float v1, float a1,
                                            float x2, float y2, float z2, float u2, float v2, float a2,
                                            float x3, float y3, float z3, float u3, float v3, float a3,
                                            float r, float g, float b) {
        emitVertex(pose, consumer, x0, y0, z0, u0, v0, r, g, b, a0);
        emitVertex(pose, consumer, x1, y1, z1, u1, v1, r, g, b, a1);
        emitVertex(pose, consumer, x2, y2, z2, u2, v2, r, g, b, a2);
        emitVertex(pose, consumer, x3, y3, z3, u3, v3, r, g, b, a3);
        emitVertex(pose, consumer, x3, y3, z3, u3, v3, r, g, b, a3);
        emitVertex(pose, consumer, x2, y2, z2, u2, v2, r, g, b, a2);
        emitVertex(pose, consumer, x1, y1, z1, u1, v1, r, g, b, a1);
        emitVertex(pose, consumer, x0, y0, z0, u0, v0, r, g, b, a0);
    }

    private static void emitVertex(PoseStack.Pose pose, VertexConsumer consumer,
                                   float x, float y, float z, float u, float v,
                                   float r, float g, float b, float strength) {
        int cr = Mth.clamp((int) (r * strength * 255.0F), 0, 255);
        int cg = Mth.clamp((int) (g * strength * 255.0F), 0, 255);
        int cb = Mth.clamp((int) (b * strength * 255.0F), 0, 255);
        consumer.addVertex(pose, x, y, z)
                .setColor(cr, cg, cb, 255)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(FULL_BRIGHT)
                .setNormal(pose, 0.0F, 1.0F, 0.0F);
    }

    private record ActiveFlash(String stationId, BlockPos deniedPos, long expiresAtMs) {}
}
