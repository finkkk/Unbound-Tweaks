# Unbound Tweaks 0.6.1

![Unbound Tweaks 封面](unbound-tweaks-cover.png)

Unbound Tweaks 是 Minecraft 1.21.1 NeoForge 的 Unbound 附属模组。玩家可以驾驶 Sable 物理飞行器往返星球与太空，使用终端管理星舰和空间站。服主可以独立配置舰队额度、空间站租期、Boss 数值和环境难度。客户端还提供 PC 与 VR 的画面、输入和过场修复。

- [安装](#安装)
- [客户端功能](#客户端功能)
- [服务端功能](#服务端功能)
- [构建与验证](#构建与验证)

## 安装

- **运行环境** · Minecraft **1.21.1**、Java **21**、NeoForge **21.1.267 或更新的 21.1.x**、Unbound **0.18.2 或兼容版本**。VR 望远镜和火箭镜头的适配钩子针对 **Unbound 0.18.2**。
- **多人服** · 将同版本的 `unbound-tweaks-0.6.1.jar` 放入服务端和客户端的 `mods`。客户端负责本地画面、输入和界面，服务端负责物品、限额、租期、跨维和 Boss 数据。单人存档由内置服务器执行服务端规则。
- **可选模组** · Sable 提供物理结构跨维的基础，0.6.1 使用 Sable **2.0.6** 构建。Create: Aeronautics 可用于组装和驾驶飞行器。Flan、Dimensional Sable、Sable Quota、Drive By Wire、Iris、Vivecraft、Mino++、IMBlocker、Corpse 和 L2 系列的联动在对应环境中启用。

## 客户端功能

### PC 与 VR 的宇航服显示

默认隐藏本客户端在游戏世界中看到的 Unbound 宇航服外观。**PC 和 VR 都适用**，涵盖第一人称、第三人称以及其他玩家身上的宇航服。执行 `/spacesuitrender true` 或打开 `renderSpacesuits` 可恢复显示，执行 `/spacesuitrender false` 可再次隐藏。Vivecraft 进入 VR 模式时，本人在游戏世界中的宇航服始终隐藏，其他玩家的外观遵循你的设置。宇航服界面仍可预览外观。氧气、电量、模块和防护仍照常运作。

### Vivecraft 望远镜、火箭镜头与 Mino++ 联动

- **望远镜画面** · 将 Unbound 的观测星空绘制到 VR 双眼视图，使用各眼的投影，保留头部转向和望远镜缩放。转动头显即可瞄准星体。可用 `vivecraftTelescopeCompat` 开关控制。
- **准心与交互** · 用头显中心准心瞄准星体，按 Vivecraft 已绑定的「攻击／破坏」键选择。默认使用右手扳机的玩家可直接按右手扳机，自定义过的玩家沿用自己的绑定。暂停键会先退出观测，观测时由望远镜准心接管 VR 准心。
- **火箭过场** · 火箭倒数、上升和离境阶段可在 VR 中使用 Unbound 的外部镜头位置，保留双眼间距和头显跟踪。火箭 2D 转维动画后血条、饥饿条和物品栏消失的问题仍待定位。
- **Mino++** · VR 转场等时机暂时没有命中目标或世界实例时，跳过 Mino 游戏桌的光标拾取，避免读取空目标。

### Iris 光影、机器模型与远景

| 改动 | 解决的问题 | 客户端配置键 |
| --- | --- | --- |
| Iris 天空与望远镜 | 修复星云、望远镜星空和陨石光效在部分光影下过曝、遮挡错位或边缘生硬的问题。启用 TAAU 的光影会对齐缩放后的深度与全屏画面。 | `irisShaderCompat` |
| Iris 半透明光效 | 发射台光柱外层、光环和角柱光球、能量射线与力场光晕改在光影世界渲染完成后绘制，修正光晕被天空覆盖或变成硬边实心块，同时保留前景遮挡。 | `irisBeamGlowCompat` |
| 界面与物品全亮 | 保留原版全亮像素，修正雨天、雷暴、夜间及世界事件中菜单字体、背包物品和 JEI 图标发黄变暗。世界本身的环境调色照常。 | `preserveFullBrightLightmap` |
| 空间站交通与离屏模型 | 让空间站背景飞船的船身和尾焰使用一致的数量，修复粒子倍率造成的闪烁和错位。空间站核心、星门、轨道发射台等大模型在核心方块移出视野时也能正确绘制。 | `fixOffScreenBlockEntityCulling` |
| 发射台远景光柱 | 地表的远景冲天光柱可以单独关闭或限距，默认最远 **4000 格**，距离设为 `0` 时跟随客户端区块视距。常规近景光柱和从太空看地表的轨道光柱继续显示。 | `distantEmitterBeam`、`distantEmitterBeamRange` |
| Sable 物理化机器 | 修正远端存储坐标造成的视锥与遮挡误判，解决物理化后的创造电池、燃油发电机等 Unbound 机器隐身，也处理 EntityCulling 的同类误判。 | `fixSableSubLevelRendering` |

### 输入、边界提示与管理界面

- **IMBlocker 中文输入** · 自动放行 Unbound 的九个自绘输入场景，包括空间站改名与拆解确认、星舰改名、着陆信标、导航仪、名册、星图、日志、手册及任务搜索。可用 `imBlockerUnboundCompat` 控制自动适配。
- **空间站建造边界** · 平时隐藏。输入 `/stationboundary on` 可在站点附近常驻显示六面蓝色边界，`/stationboundary off` 可关闭常驻显示。服务端拦截站点附近的越界放置时，会短暂闪出红色边界，指示对应的一面。边界是视觉提示，玩家和载具可以穿过。
- **Sable 跨维过场** · 载人结构跨维时复用 Unbound 的星舰过场，显示起点、目的地和天体配色。切维度和接收地形时保持过场衔接，航行取消或退出服务器时释放过场。
- **舰队、空间站和 Boss 界面** · 两个管理终端支持分页、筛选、刷新和复制坐标。Boss 编辑器支持搜索、分页、倍率预览与保存检查。这些界面的数据和可执行操作由服务器授权，详见下文。

客户端设置可通过 NeoForge 模组列表中的 **Unbound Tweaks → 配置** 修改，也可编辑 `config/unboundtweaks-client.toml`。表内修复和望远镜兼容默认开启，宇航服外观默认关闭。

## 服务端功能

### Sable 物理结构进太空与返航

1. 用 Sable 物理化飞行器，例如用 Create: Aeronautics 组装。至少一名玩家随结构飞行，越过星球的离境高度后进入该天体所属的太空维度。
2. 在太空飞入开放星球的再入范围后，从该星球的高空继续飞行。默认要求至少一名乘员已解锁目的地，OP 可以绕过解锁检查。出发的探索门槛默认是 `0`，设为正数时取乘员中的最高已探索星球数。
3. 跨维时搬迁整组相连的物理结构及其方块实体、容器和随船乘员，尝试恢复座位、乘坐关系及机械动力。跨维后会限制过高的入轨速度，降低抛离船体的可能。

- **跨维引擎** · 仅装 Sable 时使用内置搬迁逻辑，装有 Dimensional Sable 时复用其跨维引擎。目的地先用临时区块票据预加载，返航时随飞行器预计覆盖范围更新票据。目标结构无法安置或区块加载超时时会取消本次跃迁。
- **高度与数据迁移** · 目标维度高度不足时，整体调整结构的存储层，保持各部分的相对位置，迁移方块实体中跟随船体的坐标。太空再入使用整段飞行路径判定，减少高速飞过边界却未触发的情况。
- **Drive By Wire** · 同一趟跃迁中，两端都随船迁移的接线会重建，控制枢纽在存储层调整后也会跟着更新。仍留在原维度的接线端点无法跟随。
- **Sable Quota 与 Create** · 跨维搬迁同时转移 Sable Quota 的归属和计数资料。支持在目标世界恢复搬迁后的机械动力网络，并处理到达时的玩家位置同步。
- **Unbound 通用离境高度** · `spaceExitHeightOffset` 默认是建筑上限再加 **96 格**，范围为 `0–2048`，用于调整离境高度。共用此高度的 Unbound 星舰、个人太空飞行、返航高度及 HUD 和天空过渡也会随之调整。

| 管理员指令 | 服务端配置键 | 默认值／效果 |
| --- | --- | --- |
| `/unboundtweaks physics status` |  | 查看引擎和当前航行规则 |
| `/unboundtweaks physics enabled <true\|false>` | `physicsSpaceflightEnabled` | `true`，关闭时取消等待中的跨维 |
| `/unboundtweaks physics requireUnlock <true\|false>` | `physicsSpaceflightRequirePlanetUnlock` | `true`，需要解锁目的地 |
| `/unboundtweaks physics minPlanets <数量>` | `minVisitedPlanetsForPhysicsSpaceflight` | `0`，范围 `0–64` |
| `/unboundtweaks physics cooldown <刻>` | `physicsSpaceflightCooldownTicks` | `100` 刻，约 5 秒，范围 `20–1200` |

### Flan 领地与 Unbound 星舰

安装 Flan 后，领地和子领地默认始终放行对所有 Unbound 星舰实体的右键交互。即使领地未给访客开放星舰权限，拥有 Unbound 船员权限的玩家仍可登舰并开走自己的船。Unbound 的船员、舰船归属和损毁器权限，以及 Flan 对其他实体、方块和容器的保护照常生效。

服务端 `config/unboundtweaks-server.toml` 中的 `flanAllowShipInteraction` 默认为 `true`。设为 `false` 即恢复 Flan 原来的领地判定。联动适配 Flan **1.12.9**（Minecraft 1.21.1 NeoForge），仅在安装 Flan 时生效。

### Unbound 星舰管理、额度与损毁器

![星舰管理终端的管理员视图](docs/images/ship-terminal.png)

- **星舰管理终端** · 手持右键查看自己的舰队。OP 可以切换到全服视图，按舰主、舰名、维度和状态查找，也可一键只看选中舰主。详情显示舰型、坐标、模块数量和货舱占用等已知信息，支持复制坐标。统计以 Unbound 的持久舰船登记为准，停在未加载区块的舰船也可查到。
- **每玩家限额** · 默认每人 **3 艘**，通过扩容最多可持有 **6 艘**。造船厂新建、掠夺者战利品改装、船舶工坊拼装和通过星舰物品放置等入口都会在消耗材料前检查额度。管理员可以启用 OP 豁免，默认关闭。
- **星舰扩容许可** · 手持右键，成功时消耗一张，永久增加本人 **1** 个名额，直到达到服主设置的上限。额度按玩家保存。0.6.0 修复了终端将实际为零的额度显示成无限的问题。
- **星舰限额总开关** · 关闭后允许不限量建造，扩容许可停用且不会被消耗。设置和已经获得的额度会保留，终端继续查询舰船。开启总开关时，也可将最高上限设为 `0` 来配置不限量。
- **星舰损毁器** · 手持右键可永久移除 Unbound 星舰、火箭、探测车或潜艇。星舰会清除登记与召舰队列，已绑定召舰信标的舰船需要在 **8 秒内**再次右键确认。损毁会疏散乘员，货物和残骸不会返还。默认仅 OP 可用，`all` 会授权所有玩家使用。

| 管理员指令 | 配置键或用途 |
| --- | --- |
| `/unboundtweaks ships enabled <true\|false>` | `shipLimitEnabled`，默认 `true` |
| `/unboundtweaks ships default <数量>` | `defaultShipsPerPlayer`，默认 `3` |
| `/unboundtweaks ships limit <数量>` | `maxShipsPerPlayer`，默认 `6`，`0` 为不限 |
| `/unboundtweaks ships exemptOp <true\|false>` | `shipLimitExemptOps`，默认 `false` |
| `/unboundtweaks ships quota get <玩家>` | 查看指定在线玩家的持有数、总额度及扩容额度 |
| `/unboundtweaks ships quota add <玩家> <数量>` | 给指定在线玩家加减额外额度 |
| `/unboundtweaks ships quota reset <玩家>` | 清除指定在线玩家的额外额度 |
| `/unboundtweaks scuttler permission <op\|all>` | `shipScuttlerPermission`，默认 `OP` |

### 玩家空间站管理、建造与续期

![太空站管理终端的管理员视图](docs/images/station-terminal.png)

- **太空站管理终端** · 手持右键查看玩家空间站，支持筛选自己和团队的站点。详情包括所属天体及已占轨道槽位、站主、等级、建造状态、模块、成员与机库数量、租期。太空坐标可查看和复制，地面发射器坐标由服务端仅向站点成员与 OP 发送。OP 可远程拆除，成员可以选择站点使用续期许可。
- **每人限建一座** · 默认普通玩家在全服、所有星球和星系合计只能拥有一座空间站，OP 豁免。建站限制在发射台投料、发射和轨道槽位申请等环节生效，玩家仍可加入团队共享站点。
- **太空放置范围** · 默认只允许在玩家空间站的立方体范围内放置方块和流体，半宽默认 **65 格**，约 **130×130×130**，范围可设为 `8–512` 格。空间站扩建层数不会改变该边界。倒桶按流体实际落点判定，普通方块交互仍可正常进行。OP 默认豁免，可单独调整。这项规则管放置范围，站点的成员权限仍由 Unbound 管理。
- **现实时间租期** · 默认初始 **168 小时（7 天）**，离线及停服期间照常计时。每张续期许可默认增加 **72 小时（3 天）**，累计剩余时间默认最多 **720 小时（30 天）**，设为 `0` 可取消上限。
- **续期方法** · 手持许可对地面发射台核心右键，可指定该站续期。在站内右键可为当前站续期，其他位置可自动选取最紧急的所属或团队站点。也可在终端选择站点，点击「许可续期」从背包消耗许可。关闭机制或已达上限时不会消耗许可。
- **预警与到期** · 在剩余 72、24、6、1 小时及 30、10、3、1 分钟分级提醒，登录时也会提示近期到期和离线期间的删除记录。**到期后系统会无条件拆除站点，站内方块、容器物品及载具等不会返还。**
- **续期总开关** · 关闭后停止分配新租期、定期预警和到期拆除，尚处在校验阶段的自动拆除会取消。重新开启时，已有记录沿用原到期时间，没有租期的现存站点获得初始租期。建站数量、边界和手动拆除是独立规则。

| 管理员指令 | 配置键或用途 |
| --- | --- |
| `/unboundtweaks station limit <true\|false>` | `limitOneStationPerPlayer`，默认 `true` |
| `/unboundtweaks station bounds enabled <true\|false>` | `stationBuildLimitEnabled`，默认 `true` |
| `/unboundtweaks station bounds radius <半宽>` | `stationBuildRadius`，默认 `65` |
| `/unboundtweaks station bounds exemptOp <true\|false>` | `stationBuildLimitExemptOps`，默认 `true` |
| `/unboundtweaks station lease config` | 查看租期规则 |
| `/unboundtweaks station lease enabled <true\|false>` | `stationLeaseEnabled`，默认 `true` |
| `/unboundtweaks station lease default <小时>` | `stationDefaultLeaseHours`，默认 `168` |
| `/unboundtweaks station lease extend <小时>` | `stationLeaseExtendHours`，默认 `72` |
| `/unboundtweaks station lease max <小时>` | `stationMaxLeaseHours`，默认 `720` |
| `/unboundtweaks station lease info <站点 ID>` | 查看剩余时间和到期时间 |
| `/unboundtweaks station lease add <站点 ID> <小时>` | 给指定站点加减租期 |
| `/unboundtweaks station lease set <站点 ID> <小时>` | 从当前时间起设定指定站点的剩余租期 |

### 空间站拆除、清扫和太空存档

| 操作 | 行为 |
| --- | --- |
| `/unboundtweaks station list` | 查看全服站点与 ID。 |
| 终端「远程删除」或 `/unboundtweaks station delete <站点 ID>` | 临时加载站点和地面发射器，再执行 Unbound 拆解校验。施工、容器或储罐残留、船坞、飞船、光束电梯和零重力锻炉等阻碍可在反馈中查看。 |
| 终端警告后再次确认，或 `/unboundtweaks station delete <站点 ID> force` | 可跳过缺失蓝图方块、玩家额外方块及生物实体等警告，其余硬性校验仍生效。 |
| `/unboundtweaks station delete <站点 ID> unconditional` | 无条件拆除。到期任务使用同一模式，执行前会重查租期，以免站点已续期仍被旧任务删除。 |
| `/unboundtweaks station cleanup enabled <true\|false>` | 控制原生拆解、远程拆除和到期拆除后的遗留清扫，对应 `stationPostDeleteAreaCleanup`，默认开启。 |
| `/unboundtweaks station cleanup <天体 ID> [槽位]` | 手动清理指定空闲轨道槽位的遗留结构。槽位从 `0` 开始，省略时使用 `0`。 |

拆除会复位地面发射器，清扫覆盖边界内遗留的扩建层、外环、甲板和玩家方块，保护重叠的其他站点，并在槽位被重新占用时停止。扫描在限定时间内分批推进，跳过空区段，完成后释放临时区块加载。太空和隔离维度中清空过的区块会在存档时覆盖旧区块数据，解决手动挖空或拆站后，重启又出现旧方块的问题。

### Boss 数值、星门和祭坛

- **Boss 倍率** · 可独立调节 Unbound Boss 的最大生命值和攻击属性，最终倍率是全局配置与该 Boss 配置的乘积。单项及乘积允许 `0.01–100` 倍。全局生命 `1.5` 倍、某 Boss 生命 `2` 倍时，该 Boss 最终为 `3` 倍。实际技能伤害还受技能系数影响。
- **游戏内编辑器** · OP 使用 `/unboundtweaks boss ui` 打开，可按名称或 ID 搜索，编辑全局和单体倍率，预览实际属性或最终倍率并一次保存。在其他管理员已保存新版本时，旧界面会要求刷新后再提交。
- **应用与存档** · 召唤或加载 Boss 时应用倍率，保存和重载设置也会更新已加载的 Boss。改变最大生命值时保留当前血量比例，满血仍是满血。全局与单体配置保存到世界根目录的 `unboundtweaks-bosses.json`。
- **星门可开采** · 生存模式可以挖掘 Unbound 星门框架与核心，开启时硬度为 **100**，沿用原有战利品表。对应 `stargateMining`，默认开启。
- **Boss 祭坛保护** · 生存模式无法破坏祭坛，且祭坛获得基岩级抗爆能力。对应 `bossAltarProtection`，默认开启。

```text
/unboundtweaks boss get global
/unboundtweaks boss get <Boss ID>
/unboundtweaks boss set global health 1.5
/unboundtweaks boss set <Boss ID> damage 1.25
/unboundtweaks boss reset <global|all|Boss ID>
/unboundtweaks boss reload
```

`bossMultipliers` 控制倍率与管理指令，`bossEditor` 单独控制图形界面，默认均开启。修改这两个开关、星门开采或祭坛保护后，需重新进入世界或重启服务器。

### 生存规则与服务端联动

| 改动 | 行为与配置 |
| --- | --- |
| 死亡保留宇航服 | 默认开启，重生时继续穿戴死亡前的 Unbound 宇航服，保留模块、氧气和电量。用 `/unboundtweaks spacesuit keepOnDeath <true\|false>` 或 `keepSpacesuitOnDeath` 调整，适用于之后发生的死亡。原版 `keepInventory` 仍可正常使用。 |
| 环境伤害倍率 | 默认每次缺氧、极端冷热、酸蚀伤害为原来的 **1.5 倍**，保留原本扣血频率。`environmentDamageMultiplier` 支持 `1.0–4.0`，设为 `1.0` 即恢复原伤害。 |
| 莱特兰兼容 | 检测到 L2 Complements 或 L2 Hostility 时，Unbound 的真空、温度、压力、酸蚀、冰雹、微陨石、辐射等环境危险仍可正常伤害玩家。同伤害类型下来自生物或武器的攻击继续遵循原有免疫。 |
| Corpse 尸体 | 尸体在太空保持死亡地点与零重力，便于回收，库存和寿命照常更新。常规重力世界继续使用 Corpse 的原有行为。 |

### 新增物品与配置入口

所有新增物品均可在创造模式的「工具与实用」找到。两种终端有随模组提供的工作台配方。

| 物品 | 注册 ID | 获取与使用 |
| --- | --- | --- |
| 星舰管理终端 | `unboundtweaks:ship_terminal` | 6 铁锭、玻璃板、指南针、红石粉。右键查看星舰。 |
| 太空站管理终端 | `unboundtweaks:station_terminal` | 4 铁锭、2 金锭、玻璃板、指南针、红石粉。右键查看空间站。 |
| 星舰扩容许可 | `unboundtweaks:ship_slot_permit` | 服主可从创造栏或通过 `/give` 发放，也可另配配方。手持右键增加星舰额度。 |
| 空间站续期许可 | `unboundtweaks:station_lease_permit` | 服主可从创造栏或通过 `/give` 发放，也可另配配方。手持右键或从终端使用。 |
| 星舰损毁器 | `unboundtweaks:ship_scuttler` | 创造栏或 `/give`。手持右键载具，操作受服务端权限控制。 |

服务端规则集中在 `unboundtweaks-server.toml`，管理员指令会即时应用支持运行时修改的设置。租期和星舰限额默认均开启，可分别用 `/unboundtweaks station lease enabled false` 和 `/unboundtweaks ships enabled false` 关闭。0.6.0 保留了原有 TOML 键和存档中的舰船额外额度、站点到期记录，升级时会补上新的限额总开关。

## 构建与验证

准备 Java 21，在同一个目录放好 **Unbound、GeckoLib 和 Sable 2.0.6** 的 NeoForge JAR，构建脚本会从 Sable 和 Unbound 自动提取所需的内嵌依赖。

```powershell
.\gradlew.bat build '-PlocalModsDir=C:/Minecraft/mods'
```

Linux 和 macOS 可用 `./gradlew`。成品位于 `build/libs/`。开发运行时可加 `-PrunWithSable` 启用 Sable。

0.6.1 已适配 Unbound 0.18.2，主代码和 GameTest 代码均通过编译；完整游戏内回归仍需在 0.18.2 环境重跑。此前 0.6.0 在四种专用服务端组合各通过 **33 项 GameTest**，分别是 Sable + Drive By Wire、Sable + Dimensional Sable + Drive By Wire、仅 Sable、无 Sable。测试覆盖跨维往返、线控、额度、续期、存档、Boss 和生存规则。空间站传回地球时遇到的 TPS 瞬降仍需独立采样确认。

## 许可证

[MIT](LICENSE)
