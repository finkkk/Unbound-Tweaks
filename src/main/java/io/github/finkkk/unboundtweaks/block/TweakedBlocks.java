package io.github.finkkk.unboundtweaks.block;

import io.github.finkkk.unboundtweaks.UnboundTweaks;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;

/**
 * Unbound 方块属性覆盖的目标键与数值常量。
 */
public final class TweakedBlocks {
    public static final ResourceKey<Block> GATE_FRAME = key("gate_frame");
    public static final ResourceKey<Block> GATE_CORE = key("gate_core");
    public static final ResourceKey<Block> BOSS_ALTAR = key("boss_altar");

    /** 生存模式挖掘星门框架/核心时的目标正硬度（原版 Unbound 为 -1 不可破坏）。 */
    public static final float STARGATE_HARDNESS = 100.0F;
    /** 生存模式不可破坏硬度。 */
    public static final float UNBREAKABLE_HARDNESS = -1.0F;
    /** 祭坛保护开启时的抗爆值（与基岩同级）。 */
    public static final float ALTAR_BLAST_RESISTANCE = 3_600_000.0F;

    private TweakedBlocks() {}

    private static ResourceKey<Block> key(String id) {
        return ResourceKey.create(Registries.BLOCK, UnboundTweaks.unboundId(id));
    }
}
