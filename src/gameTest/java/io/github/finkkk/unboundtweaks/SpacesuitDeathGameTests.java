package io.github.finkkk.unboundtweaks;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import me.moltea.unbound.life.Suit;
import me.moltea.unbound.life.SuitLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(UnboundTweaks.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SpacesuitDeathGameTests {
    @GameTest(template = "empty")
    public static void equippedSpacesuitSurvivesDeathAndReload(GameTestHelper test) throws ReflectiveOperationException {
        verifyDeath(test, true, false);
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void disabledSpacesuitProtectionAllowsNormalDrops(GameTestHelper test) throws ReflectiveOperationException {
        verifyDeath(test, false, false);
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void vanillaKeepInventoryStillKeepsSpacesuit(GameTestHelper test) throws ReflectiveOperationException {
        verifyDeath(test, false, true);
        test.succeed();
    }

    private static void verifyDeath(GameTestHelper test, boolean protectSuit, boolean keepInventory)
            throws ReflectiveOperationException {
        var level = test.getLevel();
        var server = level.getServer();
        var keepInventoryRule = level.getGameRules().getRule(GameRules.RULE_KEEPINVENTORY);
        boolean previousKeepInventory = keepInventoryRule.get();
        boolean previousProtection = TweaksConfig.keepSpacesuitOnDeath();
        var profile = new GameProfile(UUID.randomUUID(), "spacesuit-test");
        var player = newPlayer(level, profile);
        var position = test.absolutePos(new BlockPos(1, 1, 1)).getCenter();
        var bounds = new AABB(position, position).inflate(3);
        player.setPos(position);

        var chest = unboundStack("spacesuit_chestplate_mk3");
        Suit.setModules(chest, List.of(unboundStack("suit_tank"), unboundStack("suit_cell")));
        Suit.setOxygen(chest, 137);
        Suit.setCharge(chest, 64);
        var suit = List.of(unboundStack("spacesuit_helmet"), chest,
                unboundStack("spacesuit_leggings"), unboundStack("spacesuit_boots"));
        var spare = unboundStack("spacesuit_chestplate_mk3");
        var ordinary = new ItemStack(Items.DIAMOND, 3);
        player.getInventory().setItem(0, ordinary.copy());
        player.getInventory().setItem(1, spare.copy());
        for (int i = 0; i < SuitLayer.SLOTS.size(); i++) {
            SuitLayer.set(player, SuitLayer.SLOTS.get(i), suit.get(i).copy());
        }
        test.assertTrue(Suit.oxygen(chest) == 137 && Suit.charge(chest) == 64,
                "The test chestpiece must contain oxygen and charge");

        try {
            keepInventoryRule.set(keepInventory, server);
            TweaksConfig.setKeepSpacesuitOnDeath(protectSuit);
            player.setHealth(0);
            player.die(level.damageSources().genericKill());

            var expectedDrops = new ArrayList<ItemStack>();
            if (!keepInventory) {
                expectedDrops.add(ordinary);
                expectedDrops.add(spare);
                if (!protectSuit) {
                    expectedDrops.addAll(suit);
                }
            }
            assertDrops(test, bounds, expectedDrops);

            // Reload the dead player before cloning, with the opposite setting now active.
            TweaksConfig.setKeepSpacesuitOnDeath(!protectSuit);
            var loaded = newPlayer(level, profile);
            loaded.load(player.saveWithoutId(new CompoundTag()));
            var respawned = newPlayer(level, profile);
            respawned.restoreFrom(loaded, false);
            boolean keepsSuit = protectSuit || keepInventory;
            test.assertTrue(Suit.worn(respawned) == keepsSuit,
                    "Unbound should recognize the retained suit as equipped immediately after respawn");
            for (int i = 0; i < SuitLayer.SLOTS.size(); i++) {
                EquipmentSlot slot = SuitLayer.SLOTS.get(i);
                var expected = keepsSuit ? suit.get(i) : ItemStack.EMPTY;
                test.assertTrue(ItemStack.matches(expected, SuitLayer.get(respawned, slot)),
                        "Incorrect respawned spacesuit stack in " + slot);
            }
            test.assertTrue(ItemStack.matches(keepInventory ? ordinary : ItemStack.EMPTY,
                    respawned.getInventory().getItem(0)), "Ordinary items should follow keepInventory");
            if (protectSuit) {
                test.assertTrue(!SuitLayer.any(loaded), "The old player must relinquish the retained suit");
                var secondClone = newPlayer(level, profile);
                secondClone.restoreFrom(loaded, false);
                test.assertTrue(!SuitLayer.any(secondClone), "A second clone must not receive a copy of the suit");
            }
        } finally {
            TweaksConfig.setKeepSpacesuitOnDeath(previousProtection);
            keepInventoryRule.set(previousKeepInventory, server);
            level.getEntities(player, bounds, entity -> entity instanceof ItemEntity || isCorpse(entity.getType()))
                    .forEach(entity -> entity.discard());
        }
    }

    private static void assertDrops(GameTestHelper test, AABB bounds, List<ItemStack> expected)
            throws ReflectiveOperationException {
        var level = test.getLevel();
        var looseItems = level.getEntitiesOfClass(ItemEntity.class, bounds);
        var actual = new ArrayList<>(looseItems.stream().map(ItemEntity::getItem).toList());
        var corpses = level.getEntitiesOfClass(Entity.class, bounds, entity -> isCorpse(entity.getType()));
        if (ModList.get().isLoaded("corpse") && !expected.isEmpty()) {
            test.assertTrue(corpses.size() == 1 && looseItems.isEmpty(), "Corpse should collect the death drops");
        }
        for (var corpse : corpses) {
            // Corpse is optional. Read its loot through its API when it is present on the test server.
            var death = corpse.getClass().getMethod("getDeath").invoke(corpse);
            for (var stack : (List<?>) death.getClass().getMethod("getAllItems").invoke(death)) {
                actual.add((ItemStack) stack);
            }
        }
        test.assertTrue(actual.size() == expected.size(), "Unexpected number of death drops: " + actual);
        for (var stack : expected) {
            int matching = java.util.stream.IntStream.range(0, actual.size())
                    .filter(i -> ItemStack.matches(stack, actual.get(i))).findFirst().orElse(-1);
            test.assertTrue(matching >= 0, "Missing expected death drop: " + stack);
            actual.remove(matching);
        }
    }

    private static boolean isCorpse(EntityType<?> type) {
        return ResourceLocation.fromNamespaceAndPath("corpse", "corpse")
                .equals(BuiltInRegistries.ENTITY_TYPE.getKey(type));
    }

    private static ServerPlayer newPlayer(ServerLevel level, GameProfile profile) {
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var player = new ServerPlayer(level.getServer(), level, profile, cookie.clientInformation());
        new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), player, cookie);
        return player;
    }

    private static ItemStack unboundStack(String path) {
        return new ItemStack(BuiltInRegistries.ITEM.getOptional(UnboundTweaks.unboundId(path)).orElseThrow());
    }
}
