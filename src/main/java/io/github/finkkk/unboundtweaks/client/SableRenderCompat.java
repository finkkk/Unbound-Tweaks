package io.github.finkkk.unboundtweaks.client;

import com.mojang.logging.LogUtils;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.slf4j.Logger;

/** Sable 子世界的客户端渲染查询。弱引用缓存允许退出世界后回收旧维度和容器。 */
public final class SableRenderCompat {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SUBLEVEL_CONTAINER_CLASS = "dev.ryanhcode.sable.api.sublevel.SubLevelContainer";

    private static volatile boolean probeDone;
    private static volatile boolean available;
    private static MethodHandle getContainerHandle;
    private static MethodHandle inBoundsHandle;

    private static volatile CachedContainer cachedContainer;

    private SableRenderCompat() {}

    /**
     * 判断方块实体是否位于 Sable 物理化子世界（SubLevel）中，且客户端修复开关已启用。
     */
    public static boolean isInSubLevel(BlockEntity blockEntity) {
        if (blockEntity == null || !ClientTweaksConfig.options().fixSableSubLevelRendering()) {
            return false;
        }
        Level level = blockEntity.getLevel();
        if (level == null) {
            return false;
        }
        return isInSubLevelInternal(level, blockEntity.getBlockPos());
    }

    /**
     * 判断当前客户端世界中的某坐标是否位于 Sable 物理化子世界（SubLevel）中，且客户端修复开关已启用。
     */
    public static boolean isInClientSubLevel(BlockPos pos) {
        if (pos == null || !ClientTweaksConfig.options().fixSableSubLevelRendering()) {
            return false;
        }
        Level level = Minecraft.getInstance().level;
        if (level == null) {
            return false;
        }
        return isInSubLevelInternal(level, pos);
    }

    private static boolean isInSubLevelInternal(Level level, BlockPos pos) {
        if (pos == null || !ensureInitialized()) {
            return false;
        }
        try {
            Object container = resolveContainer(level);
            if (container == null) {
                return false;
            }
            return (boolean) inBoundsHandle.invoke(container, pos);
        } catch (Throwable throwable) {
            available = false;
            LOGGER.warn("[Unbound Tweaks] Failed to query Sable SubLevelContainer.inBounds; disabling Sable render compat.", throwable);
            return false;
        }
    }

    private static Object resolveContainer(Level level) throws Throwable {
        // Publish the pair together so concurrent culling cannot match a level to another level's container.
        CachedContainer cache = cachedContainer;
        if (cache != null && cache.level().get() == level) {
            Object cached = cache.container().get();
            if (cached != null) {
                return cached;
            }
        }
        Object container = getContainerHandle.invoke(level);
        if (container != null) {
            cachedContainer = new CachedContainer(new WeakReference<>(level), new WeakReference<>(container));
        }
        return container;
    }

    private static boolean ensureInitialized() {
        if (probeDone) {
            return available;
        }
        synchronized (SableRenderCompat.class) {
            if (probeDone) {
                return available;
            }
            try {
                Class<?> containerClass = Class.forName(
                        SUBLEVEL_CONTAINER_CLASS, false, SableRenderCompat.class.getClassLoader());
                Method getContainer = containerClass.getMethod("getContainer", Level.class);
                Method inBounds = containerClass.getMethod("inBounds", BlockPos.class);
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                getContainerHandle = lookup.unreflect(getContainer);
                inBoundsHandle = lookup.unreflect(inBounds);
                available = true;
                LOGGER.info("[Unbound Tweaks] Detected Sable; enabled SubLevel machine visibility compatibility.");
            } catch (ClassNotFoundException ignored) {
                available = false;
            } catch (Throwable throwable) {
                available = false;
                LOGGER.warn("[Unbound Tweaks] Sable detected but SubLevelContainer bindings failed.", throwable);
            } finally {
                probeDone = true;
            }
            return available;
        }
    }

    private record CachedContainer(WeakReference<Level> level, WeakReference<Object> container) {}
}
