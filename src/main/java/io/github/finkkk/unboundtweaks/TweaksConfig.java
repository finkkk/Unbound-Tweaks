package io.github.finkkk.unboundtweaks;

import io.github.finkkk.unboundtweaks.space.StationBuildGuard;
import java.util.Locale;
import java.util.function.UnaryOperator;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * 服务端功能开关与策略配置（{@code unboundtweaks-server.toml}）。
 * <p>
 * 将配置值缓存为不可变的 {@link Options} 快照并通过 {@code volatile} 发布，确保热路径无锁读取，
 * 且在世界尚未加载或配置已卸载时安全回退到 {@link #UNLOADED}。
 */
public final class TweaksConfig {
    public static final int MAX_SHIP_LIMIT = 1000;
    public static final int DEFAULT_SHIPS_PER_PLAYER = 3;
    public static final int DEFAULT_MAX_SHIPS_PER_PLAYER = 6;
    public static final int DEFAULT_SPACE_EXIT_HEIGHT_OFFSET = 96;
    public static final int MAX_SPACE_EXIT_HEIGHT_OFFSET = 2048;
    public static final int DEFAULT_STATION_LEASE_HOURS = 168;
    public static final int DEFAULT_STATION_LEASE_EXTEND_HOURS = 72;
    public static final int DEFAULT_STATION_MAX_LEASE_HOURS = 720;
    public static final int MAX_STATION_LEASE_HOURS = 87600;
    public static final int DEFAULT_STATION_BUILD_RADIUS = 65;
    public static final int MIN_STATION_BUILD_RADIUS = 8;
    public static final int MAX_STATION_BUILD_RADIUS = 512;

    private static final double DEFAULT_ENVIRONMENT_DAMAGE_MULTIPLIER = 1.5;
    private static final ModConfigSpec SPEC;
    private static final ModConfigSpec.DoubleValue ENVIRONMENT_DAMAGE_MULTIPLIER;
    private static volatile float environmentDamageMultiplier = (float) DEFAULT_ENVIRONMENT_DAMAGE_MULTIPLIER;
    private static final ModConfigSpec.BooleanValue KEEP_SPACESUIT_ON_DEATH;
    private static volatile boolean keepSpacesuitOnDeath;
    private static final ModConfigSpec.BooleanValue PHYSICS_SPACEFLIGHT_ENABLED;
    private static final ModConfigSpec.BooleanValue PHYSICS_SPACEFLIGHT_REQUIRE_UNLOCK;
    private static final ModConfigSpec.IntValue PHYSICS_SPACEFLIGHT_MIN_PLANETS;
    private static final ModConfigSpec.IntValue PHYSICS_SPACEFLIGHT_COOLDOWN;
    private static final PhysicsSpaceflightOptions DEFAULT_PHYSICS_SPACEFLIGHT =
            new PhysicsSpaceflightOptions(true, true, 0, 100);
    private static volatile PhysicsSpaceflightOptions physicsSpaceflight = DEFAULT_PHYSICS_SPACEFLIGHT;
    private static final ModConfigSpec.BooleanValue STARGATE_MINING;
    private static final ModConfigSpec.BooleanValue BOSS_ALTAR_PROTECTION;
    private static final ModConfigSpec.BooleanValue BOSS_MULTIPLIERS;
    private static final ModConfigSpec.BooleanValue BOSS_EDITOR;
    private static final ModConfigSpec.EnumValue<ShipScuttlerPermission> SHIP_SCUTTLER_PERMISSION;
    private static final ModConfigSpec.BooleanValue FLAN_ALLOW_SHIP_INTERACTION;
    private static volatile boolean flanAllowShipInteraction;
    private static final ModConfigSpec.BooleanValue SHIP_LIMIT_ENABLED;
    private static final ModConfigSpec.IntValue DEFAULT_SHIPS_PER_PLAYER_SPEC;
    private static final ModConfigSpec.IntValue MAX_SHIPS_PER_PLAYER;
    private static final ModConfigSpec.BooleanValue SHIP_LIMIT_EXEMPT_OPS;
    private static final ModConfigSpec.IntValue SPACE_EXIT_HEIGHT_OFFSET;
    private static final ModConfigSpec.BooleanValue STATION_LEASE_ENABLED;
    private static final ModConfigSpec.IntValue STATION_DEFAULT_LEASE_HOURS;
    private static final ModConfigSpec.IntValue STATION_LEASE_EXTEND_HOURS;
    private static final ModConfigSpec.IntValue STATION_MAX_LEASE_HOURS;
    private static final ModConfigSpec.BooleanValue LIMIT_ONE_STATION_PER_PLAYER;
    private static final ModConfigSpec.BooleanValue STATION_BUILD_LIMIT_ENABLED;
    private static final ModConfigSpec.IntValue STATION_BUILD_RADIUS;
    private static final ModConfigSpec.BooleanValue STATION_BUILD_LIMIT_EXEMPT_OPS;
    private static final ModConfigSpec.BooleanValue STATION_POST_DELETE_AREA_CLEANUP;
    private static final Options UNLOADED = new Options(
            false, false, false, false,
            ShipScuttlerPermission.OP, new ShipLimits(false, DEFAULT_SHIPS_PER_PLAYER, 0, false), DEFAULT_SPACE_EXIT_HEIGHT_OFFSET,
            false, DEFAULT_STATION_LEASE_HOURS, DEFAULT_STATION_LEASE_EXTEND_HOURS, DEFAULT_STATION_MAX_LEASE_HOURS,
            false, false, DEFAULT_STATION_BUILD_RADIUS, true, false);
    private static volatile Options active = UNLOADED;

    static {
        var builder = new ModConfigSpec.Builder();
        // Keep TOML keys at the root so existing configuration files retain their values.
        ENVIRONMENT_DAMAGE_MULTIPLIER = builder.comment("【环境生存】",
                        "Unbound 缺氧、极端冷热和酸蚀的伤害倍率。1.0 为原伤害，默认 1.5。")
                .translation("unboundtweaks.configuration.environmentDamageMultiplier")
                .defineInRange("environmentDamageMultiplier", DEFAULT_ENVIRONMENT_DAMAGE_MULTIPLIER, 1.0, 4.0);
        KEEP_SPACESUIT_ON_DEATH = builder.comment(
                        "默认开启。重生后继续穿戴死亡时的 Unbound 宇航服，保留已安装模块、氧气和电量。",
                        "也可用 /unboundtweaks spacesuit keepOnDeath true|false 修改，适用于之后发生的死亡。")
                .translation("unboundtweaks.configuration.keepSpacesuitOnDeath")
                .define("keepSpacesuitOnDeath", true);
        STARGATE_MINING = builder.comment("【星门与首领】",
                        "允许生存模式玩家开采 Unbound 的星门框架和核心。重新进入世界或重启服务器后生效。")
                .translation("unboundtweaks.configuration.stargateMining")
                .worldRestart().define("stargateMining", true);
        BOSS_ALTAR_PROTECTION = builder.comment("启用后，生存模式无法破坏首领祭坛，祭坛也可抵抗爆炸。重新进入世界或重启服务器后生效。")
                .translation("unboundtweaks.configuration.bossAltarProtection")
                .worldRestart().define("bossAltarProtection", true);
        BOSS_MULTIPLIERS = builder.comment("应用存档中的首领血量和伤害倍率，并启用 /unboundtweaks boss 指令。重新进入世界或重启服务器后生效。")
                .translation("unboundtweaks.configuration.bossMultipliers")
                .worldRestart().define("bossMultipliers", true);
        BOSS_EDITOR = builder.comment("启用首领调参界面，需同时开启 bossMultipliers。重新进入世界或重启服务器后生效。")
                .translation("unboundtweaks.configuration.bossEditor")
                .worldRestart().define("bossEditor", true);
        SHIP_SCUTTLER_PERMISSION = builder.comment("【Unbound 星舰】",
                        "星舰损毁器使用权限。OP 仅限管理员，ALL 允许所有玩家。也可用 /unboundtweaks scuttler permission 修改。")
                .translation("unboundtweaks.configuration.shipScuttlerPermission")
                .defineEnum("shipScuttlerPermission", ShipScuttlerPermission.OP);
        FLAN_ALLOW_SHIP_INTERACTION = builder.comment("安装 Flan 时，让领地始终放行 Unbound 星舰实体的右键交互，默认开启。",
                        "登舰、驾驶和其他操作仍遵循 Unbound 的船员权限。")
                .translation("unboundtweaks.configuration.flanAllowShipInteraction")
                .define("flanAllowShipInteraction", true);
        SHIP_LIMIT_ENABLED = builder.comment("开启每玩家星舰限额与扩容许可。默认开启。也可用 /unboundtweaks ships enabled 修改。")
                .translation("unboundtweaks.configuration.shipLimitEnabled")
                .define("shipLimitEnabled", true);
        DEFAULT_SHIPS_PER_PLAYER_SPEC = builder.comment("每名玩家未使用星舰扩容许可时的默认建造额度。也可用 /unboundtweaks ships default 修改。")
                .translation("unboundtweaks.configuration.defaultShipsPerPlayer")
                .defineInRange("defaultShipsPerPlayer", DEFAULT_SHIPS_PER_PLAYER, 0, MAX_SHIP_LIMIT);
        MAX_SHIPS_PER_PLAYER = builder.comment("含扩容许可在内，每名玩家可持有的星舰总数上限。0 关闭星舰额度限制。也可用 /unboundtweaks ships limit 修改。")
                .translation("unboundtweaks.configuration.maxShipsPerPlayer")
                .defineInRange("maxShipsPerPlayer", DEFAULT_MAX_SHIPS_PER_PLAYER, 0, MAX_SHIP_LIMIT);
        SHIP_LIMIT_EXEMPT_OPS = builder.comment("允许管理员绕过星舰总数上限。也可用 /unboundtweaks ships exemptOp 修改。")
                .translation("unboundtweaks.configuration.shipLimitExemptOps")
                .define("shipLimitExemptOps", false);
        SPACE_EXIT_HEIGHT_OFFSET = builder.comment("出大气层所需高度，以该维度建筑上限为基准再加上此数值，单位为格。Unbound 原值为 96。")
                .translation("unboundtweaks.configuration.spaceExitHeightOffset")
                .defineInRange("spaceExitHeightOffset", DEFAULT_SPACE_EXIT_HEIGHT_OFFSET, 0, MAX_SPACE_EXIT_HEIGHT_OFFSET);
        STATION_LEASE_ENABLED = builder.comment("【玩家空间站】",
                        "按现实时间计算空间站租期。到期后自动拆除。也可用 /unboundtweaks station lease enabled 修改。")
                .translation("unboundtweaks.configuration.stationLeaseEnabled")
                .define("stationLeaseEnabled", true);
        STATION_DEFAULT_LEASE_HOURS = builder.comment("新建空间站的初始租期，单位为现实小时。168 小时为 7 天。也可用 /unboundtweaks station lease default 修改。")
                .translation("unboundtweaks.configuration.stationDefaultLeaseHours")
                .defineInRange("stationDefaultLeaseHours", DEFAULT_STATION_LEASE_HOURS, 1, MAX_STATION_LEASE_HOURS);
        STATION_LEASE_EXTEND_HOURS = builder.comment("每次使用续期许可增加的现实小时数。72 小时为 3 天。也可用 /unboundtweaks station lease extend 修改。")
                .translation("unboundtweaks.configuration.stationLeaseExtendHours")
                .defineInRange("stationLeaseExtendHours", DEFAULT_STATION_LEASE_EXTEND_HOURS, 1, MAX_STATION_LEASE_HOURS);
        STATION_MAX_LEASE_HOURS = builder.comment("通过续期许可可累积的最大剩余租期，单位为现实小时。0 不限。也可用 /unboundtweaks station lease max 修改。")
                .translation("unboundtweaks.configuration.stationMaxLeaseHours")
                .defineInRange("stationMaxLeaseHours", DEFAULT_STATION_MAX_LEASE_HOURS, 0, MAX_STATION_LEASE_HOURS);
        LIMIT_ONE_STATION_PER_PLAYER = builder.comment("每名普通玩家在全部星球和星系共可拥有一座空间站，管理员豁免。也可用 /unboundtweaks station limit 修改。")
                .translation("unboundtweaks.configuration.limitOneStationPerPlayer")
                .define("limitOneStationPerPlayer", true);
        STATION_BUILD_LIMIT_ENABLED = builder.comment("在太空中，只允许在玩家空间站的建造范围内放置方块和流体。也可用 /unboundtweaks station bounds enabled 修改。")
                .translation("unboundtweaks.configuration.stationBuildLimitEnabled")
                .define("stationBuildLimitEnabled", true);
        STATION_BUILD_RADIUS = builder.comment("以空间站中心为基准，向每个方向延伸的建造距离，单位为格。65 对应边长 130 格。也可用 /unboundtweaks station bounds radius 修改。")
                .translation("unboundtweaks.configuration.stationBuildRadius")
                .defineInRange("stationBuildRadius", DEFAULT_STATION_BUILD_RADIUS, MIN_STATION_BUILD_RADIUS, MAX_STATION_BUILD_RADIUS);
        STATION_BUILD_LIMIT_EXEMPT_OPS = builder.comment("允许管理员无视空间站建造边界。也可用 /unboundtweaks station bounds exemptOp 修改。")
                .translation("unboundtweaks.configuration.stationBuildLimitExemptOps")
                .define("stationBuildLimitExemptOps", true);
        STATION_POST_DELETE_AREA_CLEANUP = builder.comment("空间站拆除后清理其建造范围内残留的非自然方块。也可用 /unboundtweaks station cleanup enabled 修改。")
                .translation("unboundtweaks.configuration.stationPostDeleteAreaCleanup")
                .define("stationPostDeleteAreaCleanup", true);
        PHYSICS_SPACEFLIGHT_ENABLED = builder.comment("【Sable 物理结构跨维】",
                        "允许载人的 Sable 物理结构在星球和太空之间跨维。关闭会取消等待中的跨维，修改后立即生效。")
                .translation("unboundtweaks.configuration.physicsSpaceflightEnabled")
                .define("physicsSpaceflightEnabled", DEFAULT_PHYSICS_SPACEFLIGHT.enabled());
        PHYSICS_SPACEFLIGHT_REQUIRE_UNLOCK = builder.comment("再入大气层时，要求船上至少一人已解锁目标星球。")
                .translation("unboundtweaks.configuration.physicsSpaceflightRequirePlanetUnlock")
                .define("physicsSpaceflightRequirePlanetUnlock", DEFAULT_PHYSICS_SPACEFLIGHT.requirePlanetUnlock());
        PHYSICS_SPACEFLIGHT_MIN_PLANETS = builder.comment("出大气层所需的已探索星球数，取船上乘员中的最高值。0 表示不限。")
                .translation("unboundtweaks.configuration.minVisitedPlanetsForPhysicsSpaceflight")
                .defineInRange("minVisitedPlanetsForPhysicsSpaceflight", DEFAULT_PHYSICS_SPACEFLIGHT.minVisitedPlanets(), 0, 64);
        PHYSICS_SPACEFLIGHT_COOLDOWN = builder.comment("物理结构跨维完成后的冷却时间，单位为游戏刻。100 刻约为 5 秒。")
                .translation("unboundtweaks.configuration.physicsSpaceflightCooldownTicks")
                .defineInRange("physicsSpaceflightCooldownTicks", DEFAULT_PHYSICS_SPACEFLIGHT.cooldownTicks(), 20, 1200);
        SPEC = builder.build();
    }

    private TweaksConfig() {}

    static void register(ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, SPEC, "unboundtweaks-server.toml");
        var modBus = container.getEventBus();
        if (modBus != null) {
            modBus.addListener(TweaksConfig::onLoaded);
            modBus.addListener(TweaksConfig::onReloaded);
            modBus.addListener(TweaksConfig::onUnloaded);
        }
    }

    public static Options options() {
        return active;
    }

    public static float environmentDamageMultiplier() {
        return environmentDamageMultiplier;
    }

    public static boolean keepSpacesuitOnDeath() {
        return keepSpacesuitOnDeath;
    }

    public static boolean flanAllowShipInteraction() {
        return flanAllowShipInteraction;
    }

    static void setKeepSpacesuitOnDeath(boolean enabled) {
        applySetting(KEEP_SPACESUIT_ON_DEATH, enabled, () -> keepSpacesuitOnDeath = enabled);
    }

    public static PhysicsSpaceflightOptions physicsSpaceflight() {
        return physicsSpaceflight;
    }

    public static void setPhysicsSpaceflightEnabled(boolean enabled) {
        applySetting(PHYSICS_SPACEFLIGHT_ENABLED, enabled, () -> {
            var current = physicsSpaceflight;
            physicsSpaceflight = new PhysicsSpaceflightOptions(enabled, current.requirePlanetUnlock(),
                    current.minVisitedPlanets(), current.cooldownTicks());
        });
    }

    public static void setPhysicsSpaceflightRequirePlanetUnlock(boolean required) {
        applySetting(PHYSICS_SPACEFLIGHT_REQUIRE_UNLOCK, required, () -> {
            var current = physicsSpaceflight;
            physicsSpaceflight = new PhysicsSpaceflightOptions(current.enabled(), required,
                    current.minVisitedPlanets(), current.cooldownTicks());
        });
    }

    public static void setPhysicsSpaceflightMinVisitedPlanets(int count) {
        if (count < 0 || count > 64) {
            throw new IllegalArgumentException("count must be between 0 and 64");
        }
        applySetting(PHYSICS_SPACEFLIGHT_MIN_PLANETS, count, () -> {
            var current = physicsSpaceflight;
            physicsSpaceflight = new PhysicsSpaceflightOptions(current.enabled(), current.requirePlanetUnlock(),
                    count, current.cooldownTicks());
        });
    }

    public static void setPhysicsSpaceflightCooldown(int ticks) {
        if (ticks < 20 || ticks > 1200) {
            throw new IllegalArgumentException("ticks must be between 20 and 1200");
        }
        applySetting(PHYSICS_SPACEFLIGHT_COOLDOWN, ticks, () -> {
            var current = physicsSpaceflight;
            physicsSpaceflight = new PhysicsSpaceflightOptions(current.enabled(), current.requirePlanetUnlock(),
                    current.minVisitedPlanets(), ticks);
        });
    }

    /** 运行时动态修改飞船损毁器权限并立刻生效；若配置已加载则同步写回磁盘。 */
    public static void setShipScuttlerPermission(ShipScuttlerPermission permission) {
        if (permission == null) {
            throw new IllegalArgumentException("permission must not be null");
        }
        applySetting(SHIP_SCUTTLER_PERMISSION, permission, current -> current.withShipScuttlerPermission(permission));
    }

    /** 运行时动态修改默认给每位玩家的基础星舰额度并同步写回磁盘。 */
    public static void setDefaultShipsPerPlayer(int count) {
        if (count < 0 || count > MAX_SHIP_LIMIT) {
            throw new IllegalArgumentException("count must be between 0 and " + MAX_SHIP_LIMIT);
        }
        applySetting(DEFAULT_SHIPS_PER_PLAYER_SPEC, count, current -> current.withShipLimits(current.shipLimits().withBase(count)));
    }

    /** 运行时动态修改每玩家星舰最高持有上限（0 表示无限制）并同步写回磁盘。 */
    public static void setMaxShipsPerPlayer(int limit) {
        if (limit < 0 || limit > MAX_SHIP_LIMIT) {
            throw new IllegalArgumentException("limit must be between 0 and " + MAX_SHIP_LIMIT);
        }
        applySetting(MAX_SHIPS_PER_PLAYER, limit, current -> current.withShipLimits(current.shipLimits().withMax(limit)));
    }

    /** 运行时动态切换 OP 是否豁免星舰数量上限并同步写回磁盘。 */
    public static void setShipLimitExemptOps(boolean exempt) {
        applySetting(SHIP_LIMIT_EXEMPT_OPS, exempt, current -> current.withShipLimits(current.shipLimits().withExemptOps(exempt)));
    }

    public static void setShipLimitEnabled(boolean enabled) {
        applySetting(SHIP_LIMIT_ENABLED, enabled, current -> current.withShipLimits(current.shipLimits().withEnabled(enabled)));
    }

    /** 运行时修改出大气层额外高度偏移（供配置写入与测试使用）。 */
    public static void setSpaceExitHeightOffset(int offset) {
        if (offset < 0 || offset > MAX_SPACE_EXIT_HEIGHT_OFFSET) {
            throw new IllegalArgumentException("offset must be between 0 and " + MAX_SPACE_EXIT_HEIGHT_OFFSET);
        }
        applySetting(SPACE_EXIT_HEIGHT_OFFSET, offset, current -> current.withSpaceExitHeightOffset(offset));
    }

    /** 运行时动态开关空间站续期与到期自动强删机制并写回磁盘。 */
    public static void setStationLeaseEnabled(boolean enabled) {
        applySetting(STATION_LEASE_ENABLED, enabled, current -> current.withStationLeaseEnabled(enabled));
    }

    /** 运行时动态修改空间站新建初始有效期（现实小时）并写回磁盘。 */
    public static void setStationDefaultLeaseHours(int hours) {
        if (hours < 1 || hours > MAX_STATION_LEASE_HOURS) {
            throw new IllegalArgumentException("hours must be between 1 and " + MAX_STATION_LEASE_HOURS);
        }
        applySetting(STATION_DEFAULT_LEASE_HOURS, hours, current -> current.withStationDefaultLeaseHours(hours));
    }

    /** 运行时动态修改每次使用空间站续期许可增加的现实小时数并写回磁盘。 */
    public static void setStationLeaseExtendHours(int hours) {
        if (hours < 1 || hours > MAX_STATION_LEASE_HOURS) {
            throw new IllegalArgumentException("hours must be between 1 and " + MAX_STATION_LEASE_HOURS);
        }
        applySetting(STATION_LEASE_EXTEND_HOURS, hours, current -> current.withStationLeaseExtendHours(hours));
    }

    /** 运行时动态修改空间站最多可累计的剩余续期上限（现实小时，0 表示不限）并写回磁盘。 */
    public static void setStationMaxLeaseHours(int hours) {
        if (hours < 0 || hours > MAX_STATION_LEASE_HOURS) {
            throw new IllegalArgumentException("hours must be between 0 and " + MAX_STATION_LEASE_HOURS);
        }
        applySetting(STATION_MAX_LEASE_HOURS, hours, current -> current.withStationMaxLeaseHours(hours));
    }

    /** 运行时动态开关“全服每名普通玩家限建 1 座太空站（OP 豁免）”限制并写回磁盘。 */
    public static void setLimitOneStationPerPlayer(boolean limited) {
        applySetting(LIMIT_ONE_STATION_PER_PLAYER, limited, current -> current.withLimitOneStationPerPlayer(limited));
    }

    /** 运行时动态开关空间站建造边界限制并写回磁盘。 */
    public static void setStationBuildLimitEnabled(boolean enabled) {
        applySetting(STATION_BUILD_LIMIT_ENABLED, enabled, current -> current.withStationBuildLimitEnabled(enabled));
    }

    /** 运行时动态修改空间站可放置方块正方体固定半径并写回磁盘，立刻同步给所有在线客户端。 */
    public static void setStationBuildRadius(int radius) {
        if (radius < MIN_STATION_BUILD_RADIUS || radius > MAX_STATION_BUILD_RADIUS) {
            throw new IllegalArgumentException("radius must be between " + MIN_STATION_BUILD_RADIUS + " and " + MAX_STATION_BUILD_RADIUS);
        }
        applySetting(STATION_BUILD_RADIUS, radius, current -> current.withStationBuildRadius(radius));
    }

    /** 运行时动态切换 OP 是否豁免空间站建造边界限制并写回磁盘。 */
    public static void setStationBuildLimitExemptOps(boolean exempt) {
        applySetting(STATION_BUILD_LIMIT_EXEMPT_OPS, exempt, current -> current.withStationBuildLimitExemptOps(exempt));
    }

    /** 运行时动态开关空间站拆解后防遗留全域清扫机制并写回磁盘。 */
    public static void setStationPostDeleteAreaCleanup(boolean enabled) {
        applySetting(STATION_POST_DELETE_AREA_CLEANUP, enabled, current -> current.withStationPostDeleteAreaCleanup(enabled));
    }

    private static <T> void applySetting(ModConfigSpec.ConfigValue<T> entry, T value, UnaryOperator<Options> fallback) {
        applySetting(entry, value, () -> publishOptions(fallback.apply(active)));
    }

    private static synchronized <T> void applySetting(ModConfigSpec.ConfigValue<T> entry, T value, Runnable fallback) {
        if (SPEC.isLoaded()) {
            entry.set(value);
            SPEC.save();
            refreshLoaded();
        } else {
            fallback.run();
        }
    }

    private static void onLoaded(ModConfigEvent.Loading event) {
        refresh(event.getConfig());
    }

    // File changes and server config packets may only emit Reloading.
    private static void onReloaded(ModConfigEvent.Reloading event) {
        refresh(event.getConfig());
    }

    private static void onUnloaded(ModConfigEvent.Unloading event) {
        if (event.getConfig().getSpec() == SPEC) {
            active = UNLOADED;
            environmentDamageMultiplier = (float) DEFAULT_ENVIRONMENT_DAMAGE_MULTIPLIER;
            keepSpacesuitOnDeath = false;
            flanAllowShipInteraction = false;
            physicsSpaceflight = DEFAULT_PHYSICS_SPACEFLIGHT;
        }
    }

    private static void refresh(ModConfig config) {
        if (config.getSpec() == SPEC && SPEC.isLoaded()) {
            refreshLoaded();
        }
    }

    private static void refreshLoaded() {
        environmentDamageMultiplier = ENVIRONMENT_DAMAGE_MULTIPLIER.get().floatValue();
        keepSpacesuitOnDeath = KEEP_SPACESUIT_ON_DEATH.get();
        flanAllowShipInteraction = FLAN_ALLOW_SHIP_INTERACTION.get();
        var next = new Options(
                STARGATE_MINING.get(),
                BOSS_ALTAR_PROTECTION.get(),
                BOSS_MULTIPLIERS.get(),
                BOSS_EDITOR.get(),
                SHIP_SCUTTLER_PERMISSION.get(),
                new ShipLimits(SHIP_LIMIT_ENABLED.get(), DEFAULT_SHIPS_PER_PLAYER_SPEC.get(),
                        MAX_SHIPS_PER_PLAYER.get(), SHIP_LIMIT_EXEMPT_OPS.get()),
                SPACE_EXIT_HEIGHT_OFFSET.get(),
                STATION_LEASE_ENABLED.get(),
                STATION_DEFAULT_LEASE_HOURS.get(),
                STATION_LEASE_EXTEND_HOURS.get(),
                STATION_MAX_LEASE_HOURS.get(),
                LIMIT_ONE_STATION_PER_PLAYER.get(),
                STATION_BUILD_LIMIT_ENABLED.get(),
                STATION_BUILD_RADIUS.get(),
                STATION_BUILD_LIMIT_EXEMPT_OPS.get(),
                STATION_POST_DELETE_AREA_CLEANUP.get()
        );
        physicsSpaceflight = new PhysicsSpaceflightOptions(PHYSICS_SPACEFLIGHT_ENABLED.get(),
                PHYSICS_SPACEFLIGHT_REQUIRE_UNLOCK.get(), PHYSICS_SPACEFLIGHT_MIN_PLANETS.get(),
                PHYSICS_SPACEFLIGHT_COOLDOWN.get());
        publishOptions(next);
    }

    private static void publishOptions(Options next) {
        Options previous = active;
        active = next;
        if (previous.stationBuildLimitEnabled() != next.stationBuildLimitEnabled()
                || previous.stationBuildRadius() != next.stationBuildRadius()) {
            StationBuildGuard.syncIfServerRunning();
        }
    }

    public record PhysicsSpaceflightOptions(boolean enabled, boolean requirePlanetUnlock, int minVisitedPlanets,
                                            int cooldownTicks) {}

    public enum ShipScuttlerPermission {
        OP,
        ALL;

        public String commandName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public record ShipLimits(boolean enabled, int base, int max, boolean exemptOps) {
        public boolean enforced() {
            return enabled && max > 0;
        }

        ShipLimits withEnabled(boolean value) {
            return new ShipLimits(value, base, max, exemptOps);
        }

        ShipLimits withBase(int value) {
            return new ShipLimits(enabled, value, max, exemptOps);
        }

        ShipLimits withMax(int value) {
            return new ShipLimits(enabled, base, value, exemptOps);
        }

        ShipLimits withExemptOps(boolean value) {
            return new ShipLimits(enabled, base, max, value);
        }
    }

    public record Options(
            boolean stargateMining,
            boolean bossAltarProtection,
            boolean bossMultipliers,
            boolean bossEditor,
            ShipScuttlerPermission shipScuttlerPermission,
            ShipLimits shipLimits,
            int spaceExitHeightOffset,
            boolean stationLeaseEnabled,
            int stationDefaultLeaseHours,
            int stationLeaseExtendHours,
            int stationMaxLeaseHours,
            boolean limitOneStationPerPlayer,
            boolean stationBuildLimitEnabled,
            int stationBuildRadius,
            boolean stationBuildLimitExemptOps,
            boolean stationPostDeleteAreaCleanup
    ) {
        public boolean canEditBosses() {
            return bossMultipliers && bossEditor;
        }

        Options withShipScuttlerPermission(ShipScuttlerPermission value) {
            return new Options(stargateMining, bossAltarProtection, bossMultipliers, bossEditor,
                    value, shipLimits, spaceExitHeightOffset,
                    stationLeaseEnabled, stationDefaultLeaseHours, stationLeaseExtendHours, stationMaxLeaseHours,
                    limitOneStationPerPlayer, stationBuildLimitEnabled, stationBuildRadius,
                    stationBuildLimitExemptOps, stationPostDeleteAreaCleanup);
        }

        Options withShipLimits(ShipLimits value) {
            return new Options(stargateMining, bossAltarProtection, bossMultipliers, bossEditor,
                    shipScuttlerPermission, value, spaceExitHeightOffset,
                    stationLeaseEnabled, stationDefaultLeaseHours, stationLeaseExtendHours, stationMaxLeaseHours,
                    limitOneStationPerPlayer, stationBuildLimitEnabled, stationBuildRadius,
                    stationBuildLimitExemptOps, stationPostDeleteAreaCleanup);
        }

        Options withSpaceExitHeightOffset(int value) {
            return new Options(stargateMining, bossAltarProtection, bossMultipliers, bossEditor,
                    shipScuttlerPermission, shipLimits, value,
                    stationLeaseEnabled, stationDefaultLeaseHours, stationLeaseExtendHours, stationMaxLeaseHours,
                    limitOneStationPerPlayer, stationBuildLimitEnabled, stationBuildRadius,
                    stationBuildLimitExemptOps, stationPostDeleteAreaCleanup);
        }

        Options withStationLeaseEnabled(boolean value) {
            return new Options(stargateMining, bossAltarProtection, bossMultipliers, bossEditor,
                    shipScuttlerPermission, shipLimits, spaceExitHeightOffset,
                    value, stationDefaultLeaseHours, stationLeaseExtendHours, stationMaxLeaseHours,
                    limitOneStationPerPlayer, stationBuildLimitEnabled, stationBuildRadius,
                    stationBuildLimitExemptOps, stationPostDeleteAreaCleanup);
        }

        Options withStationDefaultLeaseHours(int value) {
            return new Options(stargateMining, bossAltarProtection, bossMultipliers, bossEditor,
                    shipScuttlerPermission, shipLimits, spaceExitHeightOffset,
                    stationLeaseEnabled, value, stationLeaseExtendHours, stationMaxLeaseHours,
                    limitOneStationPerPlayer, stationBuildLimitEnabled, stationBuildRadius,
                    stationBuildLimitExemptOps, stationPostDeleteAreaCleanup);
        }

        Options withStationLeaseExtendHours(int value) {
            return new Options(stargateMining, bossAltarProtection, bossMultipliers, bossEditor,
                    shipScuttlerPermission, shipLimits, spaceExitHeightOffset,
                    stationLeaseEnabled, stationDefaultLeaseHours, value, stationMaxLeaseHours,
                    limitOneStationPerPlayer, stationBuildLimitEnabled, stationBuildRadius,
                    stationBuildLimitExemptOps, stationPostDeleteAreaCleanup);
        }

        Options withStationMaxLeaseHours(int value) {
            return new Options(stargateMining, bossAltarProtection, bossMultipliers, bossEditor,
                    shipScuttlerPermission, shipLimits, spaceExitHeightOffset,
                    stationLeaseEnabled, stationDefaultLeaseHours, stationLeaseExtendHours, value,
                    limitOneStationPerPlayer, stationBuildLimitEnabled, stationBuildRadius,
                    stationBuildLimitExemptOps, stationPostDeleteAreaCleanup);
        }

        Options withLimitOneStationPerPlayer(boolean value) {
            return new Options(stargateMining, bossAltarProtection, bossMultipliers, bossEditor,
                    shipScuttlerPermission, shipLimits, spaceExitHeightOffset,
                    stationLeaseEnabled, stationDefaultLeaseHours, stationLeaseExtendHours, stationMaxLeaseHours,
                    value, stationBuildLimitEnabled, stationBuildRadius,
                    stationBuildLimitExemptOps, stationPostDeleteAreaCleanup);
        }

        Options withStationBuildLimitEnabled(boolean value) {
            return new Options(stargateMining, bossAltarProtection, bossMultipliers, bossEditor,
                    shipScuttlerPermission, shipLimits, spaceExitHeightOffset,
                    stationLeaseEnabled, stationDefaultLeaseHours, stationLeaseExtendHours, stationMaxLeaseHours,
                    limitOneStationPerPlayer, value, stationBuildRadius,
                    stationBuildLimitExemptOps, stationPostDeleteAreaCleanup);
        }

        Options withStationBuildRadius(int value) {
            return new Options(stargateMining, bossAltarProtection, bossMultipliers, bossEditor,
                    shipScuttlerPermission, shipLimits, spaceExitHeightOffset,
                    stationLeaseEnabled, stationDefaultLeaseHours, stationLeaseExtendHours, stationMaxLeaseHours,
                    limitOneStationPerPlayer, stationBuildLimitEnabled, value,
                    stationBuildLimitExemptOps, stationPostDeleteAreaCleanup);
        }

        Options withStationBuildLimitExemptOps(boolean value) {
            return new Options(stargateMining, bossAltarProtection, bossMultipliers, bossEditor,
                    shipScuttlerPermission, shipLimits, spaceExitHeightOffset,
                    stationLeaseEnabled, stationDefaultLeaseHours, stationLeaseExtendHours, stationMaxLeaseHours,
                    limitOneStationPerPlayer, stationBuildLimitEnabled, stationBuildRadius,
                    value, stationPostDeleteAreaCleanup);
        }

        Options withStationPostDeleteAreaCleanup(boolean value) {
            return new Options(stargateMining, bossAltarProtection, bossMultipliers, bossEditor,
                    shipScuttlerPermission, shipLimits, spaceExitHeightOffset,
                    stationLeaseEnabled, stationDefaultLeaseHours, stationLeaseExtendHours, stationMaxLeaseHours,
                    limitOneStationPerPlayer, stationBuildLimitEnabled, stationBuildRadius,
                    stationBuildLimitExemptOps, value);
        }
    }
}
