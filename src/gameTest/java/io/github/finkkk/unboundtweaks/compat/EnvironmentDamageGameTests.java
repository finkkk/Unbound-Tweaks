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
            Breathing.end(victim, victim.getAirSupply());
        }
        test.assertTrue(victim.getHealth() == originalHealth, "Vacuum damage should wait for the twentieth tick");
        Breathing.end(victim, victim.getAirSupply());
        float expected = 2.0F * TweaksConfig.environmentDamageMultiplier();
        test.assertTrue(Math.abs(originalHealth - victim.getHealth() - expected) < 0.001F,
                "Vacuum damage should use the configured multiplier");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void climateDamageScalesAtTheOriginalInterval(GameTestHelper test) {
        var cold = new ClimateDamageProbe(test.getLevel());
        var heat = new ClimateDamageProbe(test.getLevel());
        var acid = new ClimateDamageProbe(test.getLevel());
        for (var player : new ClimateDamageProbe[]{cold, heat, acid}) {
            player.setPos(test.absolutePos(BlockPos.ZERO).getCenter());
        }
        float expected = TweaksConfig.environmentDamageMultiplier();
        try {
            Climate.set(cold, -1.0F);
            cold.tickCount = 39;
            Climate.tick(cold);
            test.assertTrue(cold.source == null, "Climate damage should wait for the fortieth tick");

            cold.tickCount = 40;
            Climate.tick(cold);
            test.assertTrue(cold.source != null && cold.source.is(DamageTypes.FREEZE) && cold.amount == expected,
                    "Atmospheric cold should scale the freezing hit");

            Climate.set(heat, 1.0F);
            heat.tickCount = 40;
            Climate.tick(heat);
            test.assertTrue(heat.source != null && heat.source.is(Climate.HEAT) && heat.amount == expected,
                    "Extreme heat should scale the heat hit");

            Climate.setAcid(acid, 1.0F);
            acid.tickCount = 40;
            Climate.tick(acid);
            test.assertTrue(acid.source != null && acid.source.is(Climate.ACID) && acid.amount == expected,
                    "Acid exposure should scale the corrosion hit");
        } finally {
            Climate.forget(cold);
            Climate.forget(heat);
            Climate.forget(acid);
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
