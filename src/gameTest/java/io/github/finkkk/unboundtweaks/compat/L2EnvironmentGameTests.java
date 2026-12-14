package io.github.finkkk.unboundtweaks.compat;

import io.github.finkkk.unboundtweaks.UnboundTweaks;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(UnboundTweaks.MOD_ID)
@PrefixGameTestTemplate(false)
public final class L2EnvironmentGameTests {
    @GameTest(template = "empty")
    public static void environmentalImmunityStillAllowsUnboundHazards(GameTestHelper test) {
        if (!ModList.get().isLoaded("l2complements")) {
            test.succeed();
            return;
        }
        for (String hazard : List.of("vacuum", "acid", "world_acid", "world_radiation", "pressure")) {
            Husk wearer = armoredHusk(test);
            var key = ResourceKey.create(Registries.DAMAGE_TYPE, UnboundTweaks.unboundId(hazard));
            var damageType = test.getLevel().registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(key);
            float before = wearer.getHealth();
            test.assertTrue(wearer.hurt(new DamageSource(damageType), 3) && wearer.getHealth() < before,
                    "Unbound " + hazard + " should damage the wearer");
        }
        DamageSource freeze = test.getLevel().damageSources().freeze();
        Husk coldWeatherWearer = armoredHusk(test);
        test.assertTrue(L2EnvironmentCompat.applyClimateDamage(freeze, () -> coldWeatherWearer.hurt(freeze, 3)),
                "Unbound can use vanilla freezing damage for atmospheric cold");

        Husk wearer = armoredHusk(test);
        float before = wearer.getHealth();
        test.assertTrue(!wearer.hurt(test.getLevel().damageSources().fall(), 3) && wearer.getHealth() == before,
                "Environment Immunity should still prevent vanilla fall damage");
        test.assertTrue(!wearer.hurt(freeze, 3) && wearer.getHealth() == before,
                "Vanilla freezing should still be blocked after the climate damage call ends");
        test.succeed();
    }

    private static Husk armoredHusk(GameTestHelper test) {
        var key = ResourceKey.create(Registries.ENCHANTMENT,
                ResourceLocation.fromNamespaceAndPath("l2complements", "environment_immunity"));
        var enchantment = test.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
        var stack = new ItemStack(Items.IRON_HELMET);
        stack.enchant(enchantment, 1);
        Husk wearer = test.spawn(EntityType.HUSK, new BlockPos(1, 1, 1));
        wearer.setItemSlot(EquipmentSlot.HEAD, stack);
        return wearer;
    }
}
