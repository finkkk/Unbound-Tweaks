package io.github.finkkk.unboundtweaks.space.physics;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

/** Sable Quota 1.3 treats a transfer's removal as a deletion. Save the existing ownership before either warp engine runs. */
final class SableQuotaTransfer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final SableQuotaTransfer EMPTY = new SableQuotaTransfer(null, Map.of());

    private final Object data;
    private final Map<UUID, UUID> owners;

    private SableQuotaTransfer(Object data, Map<UUID, UUID> owners) {
        this.data = data;
        this.owners = owners;
    }

    static SableQuotaTransfer capture(MinecraftServer server, Set<ServerSubLevel> group) {
        if (!ModList.get().isLoaded("sable_quota") || ApiHolder.API == null) {
            return EMPTY;
        }
        try {
            var api = ApiHolder.API;
            Object data = api.getData().invoke(null, server);
            Map<UUID, UUID> owners = new LinkedHashMap<>();
            for (ServerSubLevel member : group) {
                UUID id = member.getUniqueId();
                UUID owner = (UUID) api.getOwner().invoke(data, id);
                if (owner != null) {
                    owners.put(id, owner);
                }
            }
            return owners.isEmpty() ? EMPTY : new SableQuotaTransfer(data, owners);
        } catch (ReflectiveOperationException exception) {
            throw new SableDimensionWarper.Rejected("engine", "Could not read Sable Quota ownership: " + exception);
        }
    }

    void reconcile(ServerSubLevelContainer source, ServerSubLevelContainer target, boolean arrived) {
        if (owners.isEmpty()) {
            return;
        }
        var api = ApiHolder.API;
        for (var entry : owners.entrySet()) {
            UUID id = entry.getKey();
            UUID owner = entry.getValue();
            var preferred = find(arrived ? target : source, id);
            var member = preferred != null ? preferred : find(arrived ? source : target, id);
            if (member == null) {
                continue;
            }
            try {
                UUID currentOwner = (UUID) api.getOwner().invoke(data, id);
                if (currentOwner == null) {
                    api.addStructure().invoke(data, id, owner);
                } else if (!owner.equals(currentOwner)) {
                    LOGGER.warn("Sable Quota ownership changed during transfer of structure {}", id);
                    continue;
                }
                var pos = member.logicalPose().position();
                api.updateLocation().invoke(data, id, member.getLevel().dimension(), pos.x(), pos.y(), pos.z());
            } catch (ReflectiveOperationException exception) {
                LOGGER.error("Could not reconcile Sable Quota ownership after transfer of structure {}", id, exception);
            }
        }
    }

    private static ServerSubLevel find(ServerSubLevelContainer container, UUID id) {
        return container.getSubLevel(id) instanceof ServerSubLevel member && !member.isRemoved() ? member : null;
    }

    private static final class ApiHolder {
        private static final Api API = resolve();

        private static Api resolve() {
            try {
                Class<?> data = Class.forName("com.finkkk.sable_quota.quota.QuotaSavedData");
                return new Api(data.getMethod("get", MinecraftServer.class), data.getMethod("getStructureOwner", UUID.class),
                        data.getMethod("addStructure", UUID.class, UUID.class),
                        data.getMethod("updateStructureLocation", UUID.class, ResourceKey.class, double.class, double.class, double.class));
            } catch (ReflectiveOperationException | LinkageError exception) {
                LOGGER.warn("This version of Sable Quota does not expose the supported ownership methods", exception);
                return null;
            }
        }
    }

    private record Api(Method getData, Method getOwner, Method addStructure, Method updateLocation) {}
}
