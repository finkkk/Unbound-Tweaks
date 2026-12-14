package io.github.finkkk.unboundtweaks;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("unboundtweaks")
@PrefixGameTestTemplate(false)
public final class BlockHardnessGameTests {
    @GameTest(template = "empty")
    public static void gateHardnessFollowsItsSwitch(GameTestHelper test) {
        float hardness = TweaksConfig.options().stargateMining() ? 100.0F : -1.0F;
        checkProperties(test, "gate_frame", hardness, 3_600_000.0F);
        checkProperties(test, "gate_core", hardness, 3_600_000.0F);
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void bossAltarProtectionFollowsItsSwitch(GameTestHelper test) {
        if (TweaksConfig.options().bossAltarProtection()) {
            checkProperties(test, "boss_altar", -1.0F, 3_600_000.0F);
        } else {
            checkProperties(test, "boss_altar", 3.5F, 12.0F);
        }
        checkProperties(test, "sealed_stone", -1.0F, 3_600_000.0F);
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void serverLoadsEachSwitchIndependently(GameTestHelper test) {
        var options = TweaksConfig.options();
        expectSwitch(test, "stargateMining", options.stargateMining());
        expectSwitch(test, "bossAltarProtection", options.bossAltarProtection());
        expectSwitch(test, "bossMultipliers", options.bossMultipliers());
        expectSwitch(test, "bossEditor", options.bossEditor());
        test.succeed();
    }

    private static void expectSwitch(GameTestHelper test, String name, boolean actual) {
        String expected = System.getProperty("unboundtweaks.test.expected." + name);
        if (expected != null) {
            test.assertTrue(actual == Boolean.parseBoolean(expected), "Unexpected server config value for " + name);
        }
    }

    private static void checkProperties(GameTestHelper test, String path, float hardness, float resistance) {
        Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("unbound", path));
        BlockState state = block.defaultBlockState();
        float actualHardness = state.getDestroySpeed(test.getLevel(), test.absolutePos(BlockPos.ZERO));
        test.assertTrue(actualHardness == hardness, path + " hardness: " + actualHardness + ", expected " + hardness);
        float actualResistance = block.getExplosionResistance();
        test.assertTrue(actualResistance == resistance,
                path + " blast resistance: " + actualResistance + ", expected " + resistance);
    }
}
