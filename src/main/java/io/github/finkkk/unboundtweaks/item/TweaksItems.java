package io.github.finkkk.unboundtweaks.item;

import io.github.finkkk.unboundtweaks.UnboundTweaks;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 附属模组自定义物品注册表与创造模式物品栏挂接。
 */
public final class TweaksItems {
    private static final ResourceKey<CreativeModeTab> TOOLS_AND_UTILITIES =
            ResourceKey.create(Registries.CREATIVE_MODE_TAB, ResourceLocation.withDefaultNamespace("tools_and_utilities"));
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(UnboundTweaks.MOD_ID);

    public static final DeferredItem<Item> SHIP_SCUTTLER = ITEMS.register(
            "ship_scuttler",
            () -> new ShipScuttlerItem(new Item.Properties().stacksTo(1))
    );

    public static final DeferredItem<Item> SHIP_TERMINAL = ITEMS.register(
            "ship_terminal",
            () -> new ShipTerminalItem(new Item.Properties().stacksTo(1))
    );

    public static final DeferredItem<Item> STATION_TERMINAL = ITEMS.register(
            "station_terminal",
            () -> new StationTerminalItem(new Item.Properties().stacksTo(1))
    );

    public static final DeferredItem<Item> SHIP_SLOT_PERMIT = ITEMS.register(
            "ship_slot_permit",
            () -> new ShipSlotPermitItem(new Item.Properties().stacksTo(16).rarity(Rarity.UNCOMMON))
    );

    public static final DeferredItem<Item> STATION_LEASE_PERMIT = ITEMS.register(
            "station_lease_permit",
            () -> new StationLeasePermitItem(new Item.Properties().stacksTo(16).rarity(Rarity.UNCOMMON))
    );

    private TweaksItems() {}

    public static void register(IEventBus modBus) {
        ITEMS.register(modBus);
        modBus.addListener(TweaksItems::addToCreativeTabs);
    }

    private static void addToCreativeTabs(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey().equals(TOOLS_AND_UTILITIES)) {
            event.accept(SHIP_TERMINAL.get());
            event.accept(STATION_TERMINAL.get());
            event.accept(SHIP_SLOT_PERMIT.get());
            event.accept(STATION_LEASE_PERMIT.get());
            event.accept(SHIP_SCUTTLER.get());
        }
    }
}
