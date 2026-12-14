package io.github.finkkk.unboundtweaks.compat;

import com.mojang.authlib.GameProfile;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.UnboundTweaks;
import java.util.UUID;
import me.moltea.unbound.life.Breathing;
import me.moltea.unbound.life.Climate;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(UnboundTweaks.MOD_ID)
@PrefixGameTestTemplate(false)
public final class EnvironmentDamageGameTests {
    @GameTest(template = "empty")
    public static void vacuumDamageScalesAtTheOriginalInterval(GameTestHelper test) {
        var victim = test.spawn(EntityType.HUSK, new BlockPos(1, 1, 1));
        victim.setAirSupply(0);
        float originalHealth = victim.getHealth();
        for (int tick = 0; tick < 19; tick++) {
            Breathing.end(victim);
        }
        test.assertTrue(victim.getHealth() == originalHealth, "Vacuum damage should wait for the twentieth tick");
        Breathing.end(victim);
        float expected = 2.0F * TweaksConfig.environmentDamageMultiplier();
        test.assertTrue(Math.abs(originalHealth - victim.getHealth() - expected) < 0.001F,
                "Vacuum damage should use the configured multiplier");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void climateDamageScalesAtTheOriginalInterval(GameTestHelper test) {
        var player = new ClimateDamageProbe(test.getLevel());
        player.setPos(test.absolutePos(BlockPos.ZERO).getCenter());
        float expected = TweaksConfig.environmentDamageMultiplier();
        try {
            Climate.set(player, -1.0F);
            player.tickCount = 39;
            Climate.tick(player);
            test.assertTrue(player.source == null, "Climate damage should wait for the fortieth tick");

            player.tickCount = 40;
            Climate.tick(player);
            test.assertTrue(player.source != null && player.source.is(DamageTypes.FREEZE) && player.amount == expected,
                    "Atmospheric cold should scale the freezing hit");

            Climate.set(player, 1.0F);
            player.source = null;
            Climate.tick(player);
            test.assertTrue(player.source != null && player.source.is(Climate.HEAT) && player.amount == expected,
                    "Extreme heat should scale the heat hit");

            Climate.set(player, 0.0F);
            Climate.setAcid(player, 1.0F);
            player.source = null;
            Climate.tick(player);
            test.assertTrue(player.source != null && player.source.is(Climate.ACID) && player.amount == expected,
                    "Acid exposure should scale the corrosion hit");
        } finally {
            Climate.forget(player);
        }
        test.succeed();
    }

    private static final class ClimateDamageProbe extends FakePlayer {
        private DamageSource source;
        private float amount;

        private ClimateDamageProbe(ServerLevel level) {
            super(level, new GameProfile(UUID.randomUUID(), "climate-test"));
        }

        @Override
        public boolean hurt(DamageSource source, float amount) {
            this.source = source;
            this.amount = amount;
            return true;
        }
    }
}
