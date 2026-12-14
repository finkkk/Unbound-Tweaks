package io.github.finkkk.unboundtweaks.boss;

import io.github.finkkk.unboundtweaks.TweaksConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("unboundtweaks")
@PrefixGameTestTemplate(false)
public final class BossTuningGameTests {
    private static final ResourceLocation BOSS = ResourceLocation.fromNamespaceAndPath("unbound", "selenite_colossus");
    private static final String COMMAND = "unboundtweaks boss ";

    @GameTest(template = "empty")
    public static void bossAttributesAndCommandsFollowTheirSwitches(GameTestHelper test) throws IOException {
        var level = test.getLevel();
        var server = level.getServer();
        CommandSourceStack console = server.createCommandSourceStack().withSuppressedOutput();
        var commands = server.getCommands();
        var config = server.getWorldPath(LevelResource.ROOT).resolve("unboundtweaks-bosses.json");
        var type = BuiltInRegistries.ENTITY_TYPE.get(BOSS);
        if (!(type.create(level) instanceof LivingEntity boss)) {
            throw new AssertionError("Could not create the Unbound boss " + BOSS);
        }
        if (boss instanceof Mob mob) {
            mob.setNoAi(true);
        }
        BlockPos pos = test.absolutePos(new BlockPos(0, 1, 0));
        boss.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        if (!TweaksConfig.options().bossMultipliers()) {
            verifyDisabled(test, boss, console);
            return;
        }
        var tuning = BossTuning.of(server);
        var original = tuning.settings();
        test.assertTrue(level.addFreshEntity(boss), "Boss should enter the test level");

        try {
            var uiCommand = commands.getDispatcher().parse(COMMAND + "ui", console);
            test.assertTrue((uiCommand.getContext().getNodes().size() == 3) == TweaksConfig.options().bossEditor(),
                    "The editor switch must control its command without hiding the other boss commands");
            commands.performPrefixedCommand(console, COMMAND + "reset all");
            float baseHealth = boss.getMaxHealth();
            double baseAttack = boss.getAttributeValue(Attributes.ATTACK_DAMAGE);
            boss.setHealth(baseHealth / 2);

            commands.performPrefixedCommand(console, COMMAND + "set global health 1.5");
            commands.performPrefixedCommand(console, COMMAND + "set " + BOSS + " health 1.2");
            commands.performPrefixedCommand(console, COMMAND + "set global damage 2");
            commands.performPrefixedCommand(console, COMMAND + "set " + BOSS + " damage 1.5");
            assertClose(test, Math.min(1024, baseHealth * 1.8), boss.getMaxHealth(), "combined max health");
            assertClose(test, boss.getMaxHealth() / 2, boss.getHealth(), "existing health fraction");
            assertClose(test, baseAttack * 3, boss.getAttributeValue(Attributes.ATTACK_DAMAGE), "combined attack damage");
            test.assertTrue(new BossSettingsFile(config).read().equals(tuning.settings()), "On-disk settings must match");

            commands.performPrefixedCommand(console.withPermission(0), COMMAND + "set global damage 3");
            assertClose(test, 2, tuning.settings().global().damage(), "unauthorized command must have no effect");
            commands.performPrefixedCommand(console, COMMAND + "set global damage 100");
            assertClose(test, 2, tuning.settings().global().damage(), "out-of-range combined multiplier");

            commands.performPrefixedCommand(console, COMMAND + "reload");
            assertClose(test, baseAttack * 3, boss.getAttributeValue(Attributes.ATTACK_DAMAGE), "reloading must not stack");
            var applied = tuning.settings();
            byte[] validFile = Files.readAllBytes(config);
            Files.writeString(config, "{broken", StandardCharsets.UTF_8);
            try {
                commands.performPrefixedCommand(console, COMMAND + "reload");
                test.assertTrue(tuning.settings().equals(applied), "Invalid config must not replace active settings");
            } finally {
                Files.write(config, validFile);
                tuning.reload(server);
            }

            commands.performPrefixedCommand(console, COMMAND + "reset all");
            assertClose(test, baseHealth, boss.getMaxHealth(), "reset max health");
            assertClose(test, baseHealth / 2, boss.getHealth(), "reset health fraction");
            assertClose(test, baseAttack, boss.getAttributeValue(Attributes.ATTACK_DAMAGE), "reset attack");
            test.succeed();
        } finally {
            boss.discard();
            tuning.save(server, original);
        }
    }

    private static void verifyDisabled(GameTestHelper test, LivingEntity boss, CommandSourceStack console) {
        var health = boss.getAttribute(Attributes.MAX_HEALTH);
        var attack = boss.getAttribute(Attributes.ATTACK_DAMAGE);
        var otherModifier = ResourceLocation.fromNamespaceAndPath("unboundtweaks_test", "other_mod_damage");
        attack.addPermanentModifier(new AttributeModifier(otherModifier, 2, AttributeModifier.Operation.ADD_VALUE));
        float baseHealth = boss.getMaxHealth();
        double attackWithOtherModifier = attack.getValue();
        ResourceLocation healthId = ResourceLocation.fromNamespaceAndPath("unboundtweaks", "boss_health");
        ResourceLocation damageId = ResourceLocation.fromNamespaceAndPath("unboundtweaks", "boss_damage");
        health.addPermanentModifier(new AttributeModifier(healthId, 0.5, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        attack.addPermanentModifier(new AttributeModifier(damageId, 1, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        boss.setHealth(boss.getMaxHealth() / 2);

        var commands = test.getLevel().getServer().getCommands().getDispatcher();
        test.assertTrue(commands.parse(COMMAND + "ui", console).getContext().getNodes().size() <= 1,
                "The disabled boss command branch must be inaccessible, including to the console");
        test.assertTrue(test.getLevel().addFreshEntity(boss), "Boss with existing modifiers should enter the test level");
        test.succeedWhen(() -> {
            test.assertTrue(!health.hasModifier(healthId) && !attack.hasModifier(damageId),
                    "Modifiers saved by an enabled installation must be removed");
            assertClose(test, baseHealth, boss.getMaxHealth(), "restored max health");
            assertClose(test, baseHealth / 2, boss.getHealth(), "restored health fraction");
            assertClose(test, attackWithOtherModifier, attack.getValue(), "restored attack with the other modifier");
            boss.discard();
        });
    }

    @GameTest(template = "empty")
    public static void healthScalingPreservesFullHealthAndMinimumAlive(GameTestHelper test) {
        test.assertTrue(BossTuning.scaleHealth(200.0F, 200.0F, 300.0F) == 300.0F,
                "Full health boss must remain exactly full health after scaling");
        test.assertTrue(BossTuning.scaleHealth(100.0F, 200.0F, 300.0F) == 150.0F,
                "Half health boss must keep its health ratio");
        float tiny = BossTuning.scaleHealth(0.001F, 1000.0F, 10.0F);
        test.assertTrue(tiny >= 0.01F && tiny <= 10.0F,
                "Living boss scaled health must stay above safe minimum threshold");
        test.succeed();
    }

    private static void assertClose(GameTestHelper test, double expected, double actual, String label) {
        test.assertTrue(Math.abs(expected - actual) < 0.01, label + " expected " + expected + ", got " + actual);
    }
}
