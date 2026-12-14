# Unbound Tweaks 0.6

![Unbound Tweaks 封面](unbound-tweaks-cover.png)

Unbound Tweaks 是 Minecraft **1.21.1 NeoForge** 的 Unbound 附属模组。0.6 的主要内容是 **Sable 物理结构跨维飞行、星舰与空间站管理、Boss 数值调整**。

## 安装

- Minecraft **1.21.1**，NeoForge **21.1.267 或更新的 21.1.x**，Java **21**，Unbound **0.18.0 或兼容版本**。
- 将 `unbound-tweaks-0.6.0.jar` 放入 `mods`。多人服在服务端安装；管理终端、Boss 编辑器、VR 和画面修复需要对应客户端也安装本模组。
- 物理结构飞行需要 **Sable**，此版本以 **2.0.6** 验证。Create: Aeronautics 可以用于组装和驾驶飞行器。Drive By Wire、Sable Quota 和 Dimensional Sable 按已安装的模组启用相应联动。

## Sable 物理结构进太空

乘员搭乘 Sable 飞行器，上升越过星球离境高度后，整组相连的物理结构会转移到对应太空维度。驾驶飞行器进入开放星球的再入范围即可返航。服务器会提前加载落点，并根据目标维度的高度范围调整结构的存储坐标。

- 结构、机器和容器随船转移，并恢复跨维前的乘坐关系。
- 同一趟飞行中两端都随结构迁移的 **Drive By Wire** 接线会跟随飞船。出入轨需要调整存储高度时，随船的控制枢纽坐标也会相应更新。
- 支持按已探索星球数限制出发、按星球解锁限制返航，以及设置跨维冷却。管理员可用 `/unboundtweaks physics status` 查看状态，或用 `/unboundtweaks physics enabled false` 关闭物理结构跨维。

## 星舰管理

![星舰管理终端的管理员视图](docs/images/ship-terminal.png)

手持 **星舰管理终端** 右键打开舰队列表。玩家可以查看自己的星舰位置、维度、状态、模块与货舱信息；OP 可以查看全服列表，并按舰主、舰名、维度或状态筛选。统计覆盖 Unbound 已登记的星舰，包括停在未加载区块中的舰船。

限额默认每人 **3 艘**，通过 **星舰扩容许可** 可提高至 **6 艘**。管理员可调整默认额度、最高上限、个人额外额度及 OP 豁免。**星舰损毁器**的使用权限可另行配置，绑定召舰信标的星舰有二次确认保护。

## 空间站管理

![太空站管理终端的管理员视图](docs/images/station-terminal.png)

手持 **太空站管理终端** 右键查看玩家站点、所属天体、模块、成员与机库概况。轨道坐标公开，地面发射器坐标仅成员和 OP 可见。服务器可设置每人限建一座、空间站建造范围及管理员豁免。OP 可在终端远程拆除站点，拆除流程支持结构检查、机库处理及分批清扫。

启用续期时，新空间站默认获得 **168 小时**租期；每张 **空间站续期许可**默认增加 **72 小时**，剩余租期上限默认 **720 小时**。租期按现实时间计算，**到期自动拆除会清理空间站和站内物品**。关闭续期后，新建站点不分配租期，未执行拆除的到期任务会停止。重新开启时，无租期的现存站点会获发初始租期，已有记录继续使用原到期时间。

### 服务器总开关

两个选项均默认开启，管理员可用指令即时切换，也可以修改服务器的 `unboundtweaks-server.toml`。

| 功能 | 关闭指令 | 配置键 |
| --- | --- | --- |
| 空间站续期、预警和到期拆除 | `/unboundtweaks station lease enabled false` | `stationLeaseEnabled` |
| 星舰数量限制及扩容许可 | `/unboundtweaks ships enabled false` | `shipLimitEnabled` |

将指令中的 `false` 改为 `true` 即可开启。星舰总开关保留原先的额度设置和已获得的扩容次数；`/unboundtweaks ships limit 0` 仍可用于设置不限量。空间站每人限建、建造范围和手动拆除由各自的规则控制。

## Boss 数值调整

通过 `/unboundtweaks boss ui` 打开编辑器，调整全局或指定 Boss 的**生命值和伤害倍率**。单体倍率和全局倍率相乘，例如全局生命值 `1.5` 倍、某 Boss 的生命值 `2` 倍，最终就是 `3` 倍。倍率随存档保存，也可以用指令管理：

```text
/unboundtweaks boss get global
/unboundtweaks boss set global health 1.5
/unboundtweaks boss set <Boss ID> damage 1.25
/unboundtweaks boss reset all
```

## 其他调整与联动

- **生存与探索** · 宇航服默认随玩家重生，保留模块、氧气和电量；可调整环境伤害倍率；提供星门开采及 Boss 祭坛保护选项。
- **渲染** · 修复部分 Iris 光影下的天空、发射台光柱和全亮贴图显示，补齐大型机器与 Sable 结构的离屏渲染。可调整远景发射台光柱距离。
- **PC / VR** · 默认隐藏所有玩家的宇航服外观，可用 `/spacesuitrender true` 恢复；Vivecraft VR 仍隐藏本人的宇航服。VR 望远镜使用头显中心准心与现有攻击键选星，并支持缩放。
- **其他联动** · 改善莱特兰免疫与 Unbound 环境伤害的兼容性，修正 Corpse 尸体在太空中的重力，支持 IMBlocker 在 Unbound 自绘输入框中输入中文，并修复部分空间区块的存盘与清理问题。

## 从源码构建

准备 Java 21，并在同一个目录放好 **Unbound、GeckoLib、Sable 2.0.6** 的 NeoForge JAR。项目从 Sable 和 Unbound 的 JAR 中自动提取编译所需的内嵌依赖。

```powershell
.\gradlew.bat build '-PlocalModsDir=C:/Minecraft/mods'
```

Linux 和 macOS 可用 `./gradlew`。构建产物在 `build/libs/`。需要在开发环境中运行 Sable 时，加入 `-PrunWithSable`。

## 许可证

[MIT](LICENSE)
