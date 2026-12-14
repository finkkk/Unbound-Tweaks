package io.github.finkkk.unboundtweaks.boss;

import io.github.finkkk.unboundtweaks.UnboundTweaks;
import java.util.function.Consumer;
import java.util.stream.Stream;
import me.moltea.unbound.api.creature.CreatureTags;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;

/** 基于 Unbound 实体标签的 Boss 目录和默认属性查询。 */
final class BossCatalog {
    private BossCatalog() {}

    static boolean isUnboundId(ResourceLocation id) {
        return id != null && UnboundTweaks.UNBOUND_MOD_ID.equals(id.getNamespace());
    }

    static boolean isUnboundEntity(Entity entity) {
        return entity != null && isUnboundId(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()));
    }

    /** 返回当前注册表中所有属于 Unbound 命名空间的 Boss ID（按字典序稳定排序）。 */
    static Stream<ResourceLocation> bossIds() {
        return BuiltInRegistries.ENTITY_TYPE.getTag(CreatureTags.BOSSES).stream()
                .flatMap(tag -> tag.stream())
                .flatMap(holder -> holder.unwrapKey().stream())
                .map(ResourceKey::location)
                .filter(BossCatalog::isUnboundId)
                .sorted();
    }

    static boolean isKnownBoss(ResourceLocation id) {
        return isUnboundId(id)
                && BuiltInRegistries.ENTITY_TYPE.getHolder(ResourceKey.create(Registries.ENTITY_TYPE, id))
                        .filter(holder -> holder.is(CreatureTags.BOSSES))
                        .isPresent();
    }

    static AttributeSupplier defaultAttributes(ResourceLocation id) {
        if (id == null) {
            return null;
        }
        return BuiltInRegistries.ENTITY_TYPE.getOptional(id)
                .map(BossCatalog::defaultAttributes)
                .orElse(null);
    }

    @SuppressWarnings("unchecked")
    static AttributeSupplier defaultAttributes(EntityType<?> type) {
        // 先核验 DefaultAttributes 是否存在条目，防止标签内混入非 LivingEntity 或未注册属性的类型导致异常。
        if (type == null || !DefaultAttributes.hasSupplier(type)) {
            return null;
        }
        return DefaultAttributes.getSupplier((EntityType<? extends LivingEntity>) type);
    }

    static void forEachLoadedUnboundLiving(MinecraftServer server, Consumer<LivingEntity> action) {
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof LivingEntity living && isUnboundEntity(living)) {
                    action.accept(living);
                }
            }
        }
    }
}
