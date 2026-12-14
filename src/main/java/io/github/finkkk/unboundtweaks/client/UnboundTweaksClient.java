package io.github.finkkk.unboundtweaks.client;

import io.github.finkkk.unboundtweaks.UnboundTweaks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/**
 * 客户端专用模组入口，仅在 {@link Dist#CLIENT} 侧由 NeoForge 加载。
 */
@Mod(value = UnboundTweaks.MOD_ID, dist = Dist.CLIENT)
public final class UnboundTweaksClient {
    public UnboundTweaksClient(ModContainer container) {
        ClientTweaksConfig.register(container);
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        ImBlockerCompat.install(container.getEventBus());
        IrisBeamCompat.install();
        ClientBossEditor.install();
        ClientPhysicsFlight.install();
        ClientShipTerminal.install();
        ClientStationTerminal.install();
        StationBoundaryRenderer.install();
    }
}
