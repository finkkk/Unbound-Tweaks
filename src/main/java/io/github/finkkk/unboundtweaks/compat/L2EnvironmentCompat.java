package io.github.finkkk.unboundtweaks.compat;

import io.github.finkkk.unboundtweaks.UnboundTweaks;
import java.util.function.BooleanSupplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;

public final class L2EnvironmentCompat {
    private static final TagKey<DamageType> HAZARDS =
            TagKey.create(Registries.DAMAGE_TYPE, UnboundTweaks.id("unbound_environment"));
    private static final ThreadLocal<DamageSource> CLIMATE_DAMAGE = new ThreadLocal<>();

    private L2EnvironmentCompat() {}

    public static boolean bypassesL2Immunity(DamageSource source, TagKey<DamageType> queriedTag) {
        // Some Unbound damage types are also used by weapons. Only bypass immunity for the ambient sources.
        return queriedTag.equals(DamageTypeTags.BYPASSES_EFFECTS) && source.getEntity() == null
                && (source.is(HAZARDS) || CLIMATE_DAMAGE.get() == source);
    }

    public static boolean applyClimateDamage(DamageSource source, BooleanSupplier hurt) {
        DamageSource previous = CLIMATE_DAMAGE.get();
        CLIMATE_DAMAGE.set(source);
        try {
            return hurt.getAsBoolean();
        } finally {
            if (previous == null) {
                CLIMATE_DAMAGE.remove();
            } else {
                CLIMATE_DAMAGE.set(previous);
            }
        }
    }
}
