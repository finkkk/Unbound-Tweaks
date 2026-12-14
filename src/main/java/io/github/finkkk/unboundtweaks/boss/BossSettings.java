package io.github.finkkk.unboundtweaks.boss;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.resources.ResourceLocation;

/**
 * 不可变的 Boss 倍率配置快照。
 * <p>
 * 保证任意实例始终处于规范状态：全局倍率、单 Boss 倍率以及两者乘积均落在 [{@value #MIN_MULTIPLIER}, {@value #MAX_MULTIPLIER}]
 * 范围内，且 {@link #overrides} 中不包含等于 {@link Multipliers#IDENTITY} 的冗余条目。
 */
public record BossSettings(Multipliers global, Map<ResourceLocation, Multipliers> overrides) {
    static final double MIN_MULTIPLIER = 0.01;
    static final double MAX_MULTIPLIER = 100.0;
    static final BossSettings DEFAULT = new BossSettings(Multipliers.IDENTITY, Map.of());

    public BossSettings {
        Objects.requireNonNull(global, "global");
        Objects.requireNonNull(overrides, "overrides");
        Map<ResourceLocation, Multipliers> normalized = new HashMap<>(overrides.size());
        for (var entry : overrides.entrySet()) {
            ResourceLocation id = Objects.requireNonNull(entry.getKey(), "boss id");
            Multipliers local = Objects.requireNonNull(entry.getValue(), "boss multipliers");
            try {
                global.combine(local);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException(
                        "Combined multiplier for " + id + ": " + exception.getMessage(), exception);
            }
            if (!local.equals(Multipliers.IDENTITY)) {
                normalized.put(id, local);
            }
        }
        overrides = Map.copyOf(normalized);
    }

    public Multipliers override(ResourceLocation id) {
        return overrides.getOrDefault(id, Multipliers.IDENTITY);
    }

    public Multipliers effective(ResourceLocation id) {
        return global.combine(override(id));
    }

    BossSettings withGlobal(Multipliers replacement) {
        return new BossSettings(replacement, overrides);
    }

    BossSettings withOverride(ResourceLocation id, Multipliers replacement) {
        Objects.requireNonNull(id, "boss id");
        Objects.requireNonNull(replacement, "replacement");
        Map<ResourceLocation, Multipliers> updated = new HashMap<>(overrides);
        if (replacement.equals(Multipliers.IDENTITY)) {
            updated.remove(id);
        } else {
            updated.put(id, replacement);
        }
        return new BossSettings(global, updated);
    }

    public record Multipliers(double health, double damage) {
        public static final Multipliers IDENTITY = new Multipliers(1.0, 1.0);

        public Multipliers {
            validate("health", health);
            validate("damage", damage);
        }

        public Multipliers withHealth(double value) {
            return new Multipliers(value, damage);
        }

        public Multipliers withDamage(double value) {
            return new Multipliers(health, value);
        }

        public Multipliers combine(Multipliers local) {
            Objects.requireNonNull(local, "local");
            return new Multipliers(health * local.health, damage * local.damage);
        }

        private static void validate(String attribute, double value) {
            if (!Double.isFinite(value) || value < MIN_MULTIPLIER || value > MAX_MULTIPLIER) {
                throw new IllegalArgumentException(attribute + " multiplier must be between 0.01 and 100.");
            }
        }
    }
}
