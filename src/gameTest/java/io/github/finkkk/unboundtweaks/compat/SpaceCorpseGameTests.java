package io.github.finkkk.unboundtweaks.compat;

import io.github.finkkk.unboundtweaks.UnboundTweaks;
import java.util.Objects;
import me.moltea.unbound.space.SpaceMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(UnboundTweaks.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SpaceCorpseGameTests {
    @GameTest(template = "empty")
    public static void corpseKeepsItsDeathPositionOnlyInSpace(GameTestHelper test) {
        if (!ModList.get().isLoaded("corpse")) {
            test.succeed();
            return;
        }

        var space = Objects.requireNonNull(test.getLevel().getServer().getLevel(SpaceMap.SOLAR_SYSTEM),
                "The solar system must be loaded for this test");
        var overworld = test.getLevel().getServer().overworld();
        var type = BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.fromNamespaceAndPath("corpse", "corpse"))
                .orElseThrow();
        var deathPosition = new Vec3(200.5, 100.25, -220.5);
        var saved = new CompoundTag();
        var corpse = Objects.requireNonNull(type.create(space));
        try {
            corpse.setPos(deathPosition);
            corpse.setDeltaMovement(new Vec3(1, -2, 1));
            test.assertTrue(space.addFreshEntity(corpse), "Corpse should spawn in the solar system");
            test.assertTrue(corpse.isNoGravity() && corpse.getDeltaMovement().equals(Vec3.ZERO),
                    "Spawning in space should disable gravity and clear motion");
            for (int tick = 0; tick < 10; tick++) {
                corpse.tick();
            }
            test.assertTrue(corpse.position().equals(deathPosition), "The corpse should stay at the death position");
            test.assertTrue(corpse.save(saved), "The corpse should be saved");
        } finally {
            corpse.discard();
        }

        var restored = Objects.requireNonNull(type.create(space));
        try {
            restored.load(saved);
            test.assertTrue(space.addFreshEntity(restored), "The saved corpse should reload in space");
            restored.tick();
            test.assertTrue(restored.isNoGravity() && restored.position().equals(deathPosition),
                    "Reloading in space should preserve the death position");
        } finally {
            restored.discard();
        }

        var returned = Objects.requireNonNull(type.create(overworld));
        try {
            returned.load(saved);
            test.assertTrue(overworld.addFreshEntity(returned), "The saved corpse should load in the Overworld");
            returned.tick();
            test.assertTrue(!returned.isNoGravity() && returned.getY() < deathPosition.y,
                    "A corpse moved out of space should fall again");
        } finally {
            returned.discard();
        }
        test.succeed();
    }
}
