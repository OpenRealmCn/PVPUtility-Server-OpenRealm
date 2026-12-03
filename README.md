# PVPUtility-Server-OpenRealm

跨版本模块化 Spigot / Paper PVP 道具插件，优先适配 **Minecraft 1.8.9 (1.8.8 服务端)**、**1.20.1** 与 **26.3**（Java 8 字节码目标，可运行于 Java 8 ~ Java 25 环境）。

## 运行环境要求

- **服务端核心**：Spigot / Paper / Purpur 1.8.8 ~ 26.3
- **强制前置插件**：[PacketEvents 2.x](https://modrinth.com/plugin/packetevents)（`2.14.0+` 完整支持 1.8.8 ~ 26.3）
- **内置 Shaded 库**（已重定位打包，**无需**服主额外安装）：
  - `Item-NBT-API 2.16.1`（兼容 1.8.8 根 NBT、1.20.1 NBT 及 1.20.5–26.3 `minecraft:custom_data`，已包含 `META-INF/.mojang-mapped`）
  - `XSeries 13.7.1`（跨版本材质、音效、药水、粒子兼容）

## 内置道具列表（NBT 前缀：`Outility`）

| 道具名 | 模块 Key | NBT ID | 材质 | 核心机制 |
| :--- | :--- | :--- | :--- | :--- |
| §5回响珍珠 | `echo_pearl` | `Outility:echo_pearl` | 末影珍珠 | 复用原生末影珍珠飞行逻辑，碰撞方块/实体后取消传送并直接生成 1.5 秒同用户名、同皮肤的无碰撞假人残影（空中达 24 格则悬浮生成） |
| §4苦痛契约 | `pain_contract` | `Outility:pain_contract` | 下界之星 | 生命 ≤ 3 颗心拒绝使用；否则消耗并无击退扣 2 颗心，获 8s 速度 II + 3s 力量 I |
| §c噬主之刃 | `parasite_blade` | `Outility:parasite_blade` | 铁剑（默认 20 耐久） | 仅对玩家近战命中触发，免疫对方抗性提升：目标额外 1 颗心无视护甲与抗性的真伤，自身无击退扣半颗心，0.25s 内部冷却防 1.8.9 无敌帧重复触发 |
| §b静默斗篷 | `silent_cloak` | `Outility:silent_cloak` | 锁链胸甲 | 右键防穿戴并消耗，获 6s 发包级反外挂完全隐身（客户端销毁实体+拦截全量 18 类实体同步包且不删 Tab 列表）；期间禁止近战与弹射物伤害（药水伤害保留），不限制搭桥/拆桥/开箱/使用道具 |
| §d记忆残影 | `memory_echo` | `Outility:memory_echo` | 末影之眼 | 默认无冷却但触发期间不可再次使用；记录位置 4s 后强制传回；开始时显示 1s 粒子，传回前 1.5s 起持续显示粒子直至传回；死亡/退出/掉虚空取消；回归点被方块堵住直接死亡 |

## 管理指令与权限

- `/pvputil give <玩家> <道具ID|all> [数量]`（别名：`/outility`、`/pu`、`/pvpu`）
- `/pvputil list` — 查看所有已注册的模块化道具、NBT ID 及启用状态
- `/pvputil reload` — 重载 `config.yml` 及全部模块参数
- 管理员权限：`pvputility.admin`（默认 OP）

## 模块化扩展指南

如需新增更多 PVP 小工具，只需 3 步：

1. 在 `com.openrealm.pvputility.module` 下新建类继承 `AbstractUtilityItemModule`（或实现 `UtilityItemModule`）。
2. 在 `src/main/resources/config.yml` 的 `modules.<your_key>` 下添加物品与参数配置。
3. 在 `PVPUtilityPlugin#registerDefaultModules()` 中调用 `moduleManager.registerModule(new YourNewModule(this))`。

指令 `/pvputil give`、`/pvputil list`、Tab 补全、NBT ID 生成与热重载都会自动接入。

## 构建（Gradle）

```bash
./gradlew clean build
```

编译产物位于 `build/libs/PVPUtility-Server-OpenRealm-1.0.0.jar`。
