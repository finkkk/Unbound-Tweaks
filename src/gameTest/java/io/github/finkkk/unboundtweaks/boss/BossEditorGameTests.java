package io.github.finkkk.unboundtweaks.boss;

import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Change;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Save;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Values;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("unboundtweaks")
@PrefixGameTestTemplate(false)
public final class BossEditorGameTests {
    private static final ResourceLocation BOSS = ResourceLocation.fromNamespaceAndPath("unbound", "selenite_colossus");

    @GameTest(template = "empty")
    public static void editorSaveUsesOneRevisionAndOneCombinedUpdate(GameTestHelper test) {
        var current = BossSettings.DEFAULT.withGlobal(new BossSettings.Multipliers(5, 5))
                .withOverride(BOSS, new BossSettings.Multipliers(10, 10));
        UUID token = UUID.randomUUID();
        var packet = new Save(token, 12, new Values(20, 20), List.of(new Change(BOSS, new Values(2, 2))));
        var updated = BossEditor.replacement(current, 12, packet, Set.of(BOSS));
        test.assertTrue(updated != null && updated.effective(BOSS).health() == 40,
                "Global and individual edits must be applied together");
        test.assertTrue(BossEditor.replacement(updated, 13, packet, Set.of(BOSS)) == null,
                "A stale editor must not overwrite a newer revision");
        test.assertTrue(current.effective(BOSS).health() == 50, "The previous snapshot must remain immutable");
        var duplicate = new Save(token, 12, new Values(1, 1),
                List.of(new Change(BOSS, new Values(1, 1)), new Change(BOSS, new Values(2, 2))));
        expectFailure(IllegalArgumentException.class, () -> BossEditor.replacement(current, 12, duplicate, Set.of(BOSS)));
        expectFailure(IllegalArgumentException.class, () -> BossEditor.replacement(
                current, 12, new Save(token, 12, new Values(Double.NaN, 1), List.of()), Set.of(BOSS)));
        expectFailure(IllegalArgumentException.class, () -> BossEditor.replacement(current, 12, packet, Set.of()));
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void editorNetworkCodecRestrictsSaveSize(GameTestHelper test) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            UUID token = UUID.randomUUID();
            var packet = new Save(token, 3, new Values(2.0, 1.5), List.of(new Change(BOSS, new Values(1.2, 2))));
            Save.CODEC.encode(buffer, packet);
            test.assertTrue(Save.CODEC.decode(buffer).equals(packet), "Boss save packet must round-trip");

            buffer.clear();
            buffer.writeUUID(token);
            buffer.writeLong(3);
            buffer.writeDouble(2);
            buffer.writeDouble(1);
            buffer.writeVarInt(BossEditorPackets.MAX_BOSSES + 1);
            expectFailure(DecoderException.class, () -> Save.CODEC.decode(buffer));

            buffer.clear();
            buffer.writeUUID(token);
            buffer.writeLong(3);
            buffer.writeDouble(Double.NaN);
            buffer.writeDouble(1);
            buffer.writeVarInt(0);
            expectFailure(DecoderException.class, () -> Save.CODEC.decode(buffer));

            buffer.clear();
            buffer.writeUUID(token);
            buffer.writeLong(3);
            buffer.writeDouble(Double.POSITIVE_INFINITY);
            buffer.writeDouble(1);
            buffer.writeVarInt(0);
            expectFailure(DecoderException.class, () -> Save.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void bossSettingsDropsRedundantIdentityOverrides(GameTestHelper test) {
        var redundant = new BossSettings(BossSettings.Multipliers.IDENTITY,
                java.util.Map.of(BOSS, BossSettings.Multipliers.IDENTITY));
        test.assertTrue(redundant.equals(BossSettings.DEFAULT),
                "Identity overrides must be normalized out so settings equality stays canonical");
        test.assertTrue(redundant.overrides().isEmpty(), "Normalized overrides map must be empty");
        test.succeed();
    }

    private static void expectFailure(Class<? extends RuntimeException> type, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException exception) {
            if (type.isInstance(exception)) {
                return;
            }
            throw exception;
        }
        throw new AssertionError("Expected " + type.getSimpleName());
    }
}
