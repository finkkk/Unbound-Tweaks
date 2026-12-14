package io.github.finkkk.unboundtweaks.client;

import com.mojang.logging.LogUtils;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import org.slf4j.Logger;

/**
 * 与 IMBlocker（输入法冲突修复）的可选客户端联动：
 * <p>
 * Unbound 的 9 个自绘文本输入界面（空间站改名/拆解确认、星舰改名、着陆信标、导航仪、名册及各类搜索界面）
 * 未使用原版 {@code EditBox} 控件，导致 IMBlocker 默认在这些界面锁死英文输入法、无法输入中文。
 * 本类在检测到 IMBlocker 时，将这 9 个 Unbound 界面自动注册进
 * {@code IMBlockerConfig.defaultScreenWhitelist} 并触发 {@code reloadConfig()}，
 * 使玩家无需手动编辑 {@code imblocker.json} 即可正常输入中文，且支持在客户端配置中随时开关。
 */
final class ImBlockerCompat {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String IMBLOCKER_CONFIG_CLASS = "io.github.reserveword.imblocker.common.IMBlockerConfig";

    /** Unbound 0.18.0 中所有使用自绘输入（非 EditBox）的文本输入界面类名。 */
    static final List<String> UNBOUND_TEXT_SCREENS = List.of(
            "me.moltea.unbound.client.space.StationTeamScreen",
            "me.moltea.unbound.client.space.ShipScreen",
            "me.moltea.unbound.client.space.LandingBeaconScreen",
            "me.moltea.unbound.client.gps.NavPadScreen",
            "me.moltea.unbound.client.comfort.RosterScreen",
            "me.moltea.unbound.client.gui.AtlasScreen",
            "me.moltea.unbound.client.gui.JournalScreen",
            "me.moltea.unbound.client.gui.ManualScreen",
            "me.moltea.unbound.client.gui.QuestLogScreen"
    );

    private static volatile boolean clientSetupDone;
    private static volatile boolean probeCompleted;
    private static Field defaultWhitelistField;
    private static Field instanceField;
    private static Method reloadConfigMethod;

    private ImBlockerCompat() {}

    static void install(IEventBus modBus) {
        if (modBus != null) {
            modBus.addListener(ImBlockerCompat::onClientSetup);
        }
    }

    private static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            clientSetupDone = true;
            sync();
        });
    }

    /**
     * 按当前 {@link ClientTweaksConfig.Options#imBlockerUnboundCompat()} 状态同步 IMBlocker 默认白名单。
     * 仅在客户端初始化完成后执行，避免在 IMBlocker 自身完成配置加载前提前触发反射调用。
     */
    static synchronized void sync() {
        if (!clientSetupDone) {
            return;
        }
        if (!ensureInitialized()) {
            return;
        }
        boolean enabled = ClientTweaksConfig.options().imBlockerUnboundCompat();
        try {
            @SuppressWarnings("unchecked")
            List<String> defaults = (List<String>) defaultWhitelistField.get(null);
            Object instance = instanceField.get(null);
            if (defaults == null || instance == null) {
                return;
            }
            boolean changed = false;
            if (enabled) {
                for (String screen : UNBOUND_TEXT_SCREENS) {
                    if (!defaults.contains(screen)) {
                        defaults.add(screen);
                        changed = true;
                    }
                }
            } else {
                changed = defaults.removeAll(UNBOUND_TEXT_SCREENS);
            }
            if (changed) {
                reloadConfigMethod.invoke(instance);
                LOGGER.info("[Unbound Tweaks] {} {} Unbound custom input screens in IMBlocker defaultScreenWhitelist.",
                        enabled ? "Registered" : "Removed", UNBOUND_TEXT_SCREENS.size());
            }
        } catch (Throwable throwable) {
            LOGGER.warn("[Unbound Tweaks] Failed to sync Unbound screen whitelist with IMBlocker.", throwable);
        }
    }

    private static boolean ensureInitialized() {
        if (probeCompleted) {
            return defaultWhitelistField != null && instanceField != null && reloadConfigMethod != null;
        }
        probeCompleted = true;
        try {
            Class<?> configClass = Class.forName(IMBLOCKER_CONFIG_CLASS, false, ImBlockerCompat.class.getClassLoader());
            defaultWhitelistField = configClass.getField("defaultScreenWhitelist");
            instanceField = configClass.getField("INSTANCE");
            reloadConfigMethod = configClass.getMethod("reloadConfig");
            return true;
        } catch (ClassNotFoundException ignored) {
            // 未安装 IMBlocker 时静默跳过，不产生任何日志噪音。
            return false;
        } catch (Throwable throwable) {
            LOGGER.warn("[Unbound Tweaks] IMBlocker detected but reflection bindings failed.", throwable);
            defaultWhitelistField = null;
            instanceField = null;
            reloadConfigMethod = null;
            return false;
        }
    }
}
