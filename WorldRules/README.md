# WorldRules —— 每世界详细规则管理

每个世界可独立配置**上百项规则**，每项均带**中文名称 + 中文描述**，在 GUI 与命令输出中直接显示。

## 命令总览

| 命令 | 说明 |
| --- | --- |
| `/wr` | 打开规则 GUI：世界 → 分类 → 规则项 |
| `/wr set <世界> <规则键> <值>` | 设置某规则并立即应用 |
| `/wr get <世界> <规则键>` | 查询规则（显示中文名、描述、当前值） |
| `/wr keys` | 列出全部分类 |
| `/wr keys <分类>` | 查看某分类下每项规则的中文说明 |
| `/wr apply <世界>` | 立即应用某世界的全部规则 |
| `/wr list` | 列出已配置规则的世界 |
| `/wr example <世界>` | 为某世界生成完整示例规则 |
| `/wr reload` | 重载配置 |

权限：`worldrules.use`（OP）。`worldrules.bypass` 可无视行为限制，`worldrules.dimension.bypass` 可无视维度进入限制。

## 规则分类（共 10 类）

| 分类 | 内容 |
| --- | --- |
| 基础 | 游戏模式、难度、PvP、出生点坐标与朝向 |
| 时间天气 | 时间预设/精确时间、天气预设、降雨/雷暴/晴天时长 |
| 刷怪上限 | 各类生物（SpawnCategory）的同时存在数量上限 |
| 刷怪频率 | 各类生物的生成尝试间隔 tick |
| 世界边界 | 大小、中心、伤害、缓冲、警告距离/时间 |
| 高级 | 自动保存、极限模式、常驻出生区、生成标志、虚空伤害相关 |
| 世界属性 | 出生保护半径、结构生成、各类水生/环境生物上限 |
| **玩家状态** | 生命、饥饿、饱和度、经验等级/进度、飞行、速度、药水效果 |
| **行为限制** | 禁止破坏/放置/交互/PvP/攻击/丢弃/拾取/聊天/命令/传送等 29 项 |
| **游戏规则** | 原版全部 gamerule（约 51 项），每项带中文名与描述 |

## 玩家状态规则（进服/切世界时自动应用）

| 键 | 类型 | 说明 |
| --- | --- | --- |
| `player-health` | DOUBLE | 生命值（0.1~最大生命；接近死亡的低血量也会保留） |
| `player-food-level` | INT | 饥饿等级（0~20） |
| `player-saturation` | FLOAT | 饱和度（0~20） |
| `player-level` | INT | 经验等级 |
| `player-exp` | FLOAT | 经验进度（0~1） |
| `player-allow-flight` | BOOL | 是否允许飞行 |
| `player-fly-speed` | FLOAT | 飞行速度（默认 0.1） |
| `player-walk-speed` | FLOAT | 步行速度（默认 0.2） |
| `player-clear-effects` | BOOL | 是否清除所有药水效果 |
| `player-effects` | STRING | 给予药水效果，格式 `SPEED:30:1,JUMP:60:2`（效果ID:秒:等级） |

## 行为限制规则

在 `rules.yml` 对应世界的规则里把相应 `deny-*` 设为 `true` 即可禁止。需在 `config.yml` 中开启：

```yaml
settings:
  behavior-control:
    enabled: true
    creative-bypass: false
    deny-message: '&c你在该世界无法{action}！'
```

可用键（部分）：`deny-block-break`、`deny-block-place`、`deny-interact`、`deny-interact-entity`、`deny-explosions`、`deny-item-drop`、`deny-item-pickup`、`deny-inventory-open`、`deny-pvp`、`deny-attack-mobs`、`deny-damage`、`deny-fall-damage`、`deny-mob-loot`、`deny-xp-drop`、`deny-move`、`deny-sneak`、`deny-sprint`、`deny-hand-swap`、`deny-sleep`、`deny-teleport`、`deny-portal`、`deny-commands`、`deny-chat`、`deny-mob-spawning`、`deny-animal-spawning`、`deny-monster-spawning` 等。

完整列表请用 `/wr keys 行为限制` 查看（含每项中文说明）。

## 示例

```bash
# 给生存世界设置玩家状态
/wr set world player-health 20
/wr set world player-food-level 20
/wr set world player-effects SPEED:30:1

# 给小游戏世界禁止破坏与 PvP
/wr set game deny-block-break true
/wr set game deny-pvp true

# 关闭某个世界的昼夜循环（原版 gamerule）
/wr set world doDaylightCycle false

# 查看某世界所有规则的中文说明
/wr keys 玩家状态
/wr get world doDaylightCycle
```

## 说明

- 具体规则保存在 `rules.yml`，`config.yml` 只控制"规则如何被应用"的全局行为。
- 修改 `rules.yml` 后用 `/wr reload` 重载；通过 `/wr set` 或 GUI 修改则立即应用。
- 与 `WorldIsolation` 联动：隔离插件负责"背包/状态按世界组分离存储"，本插件负责"进入世界时应用该世界的规则状态"，两者互补。
- 兼容 Paper 1.21 / Folia（区域线程安全调度）。
