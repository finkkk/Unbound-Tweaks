package io.github.finkkk.unboundtweaks;

import io.github.finkkk.unboundtweaks.boss.BossTuning;
import me.moltea.unbound.api.AddonContext;
import me.moltea.unbound.api.UnboundAddon;
import me.moltea.unbound.api.creature.CreatureEvents;

public final class UnboundTweaksAddon implements UnboundAddon {
    @Override
    public void register(AddonContext context) {
        CreatureEvents.BOSS_SUMMONED.register((boss, summoner) -> BossTuning.bossSummoned(boss));
    }
}
