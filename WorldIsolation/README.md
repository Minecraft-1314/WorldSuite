# WorldIsolation

多世界**完整数据隔离**插件（背包 / 末影箱 / 经验 / 游戏模式 / 生命 / 饥饿 / 药水效果）。

核心概念是"**数据组**"：
- 同一组内的世界之间切换（默认把主世界 / 下界 / 末地放进 `main` 组）**不切换数据**，即三维度互通；
- 跨组切换世界时，自动保存玩家在旧组的数据、加载新组的数据，各组数据完全独立。

兼容 Folia（区域线程安全、异步落盘），无第三方依赖。

## 命令

| 命令 | 权限 | 说明 |
| --- | --- | --- |
| `/wi` | `worldisolation.use` | 打开数据组概览 GUI |
| `/wi info` | 同上 | 查看当前隔离状态与所在组 |
| `/wi groups` | 同上 | 列出所有隔离组及其世界 |
| `/wi reload` | 同上 | 重载配置 |
| `/wi inspect <玩家> [组]` | 同上 | 查看玩家某组数据摘要 |
| `/wi reset <玩家> <组>` | 同上 | 重置玩家某组数据 |

`worldisolation.bypass` 权限或 `settings.bypass-player-whitelist` 中的玩家完全绕过隔离。

## 配置要点（config.yml）

- `settings.enabled`：总开关。
- `isolation.*`：逐项开关哪些数据参与隔离（关掉的项跨组保持不变）。可用项：`inventory`（背包含护甲/副手）、`ender-chest`、`exp`、`gamemode`、`health`、`hunger`、`potion-effects`。
- `settings.fresh-on-first-visit`：首次进入某组时给全新初始数据；`false` 则沿用进入前状态作为该组初始数据。
- `settings.autosave-interval-minutes`：自动保存间隔（默认 5 分钟，`<=0` 关闭）；配合切换组时的即时保存，防止崩溃/断电丢进度。
- `settings.apply-delay-ticks`：进服/切世界后延迟应用数据的 tick 数（延迟期间若再次切组会重新校验，避免数据回退）。
- `settings.bypass-permission` / `settings.bypass-player-whitelist`：绕过隔离的权限与玩家白名单。
- `groups`：世界分组，`组名 -> [世界名...]`（支持内部名、别名、`NamespacedKey`）。默认：

```yaml
groups:
  main:
    - world
    - world_nether
    - world_the_end
```

把需要彼此隔离的世界放进不同组即可，例如新增：

```yaml
groups:
  main: [world, world_nether, world_the_end]
  resource: [resource_world]
  pvp: [pvp_world, pvp_nether]
```

未显式分组的世界归入 `settings.unassigned-group`（默认 `default`）。

## 数据存储

每个玩家一个 `plugins/WorldIsolation/playerdata/<UUID>.yml`，内部按组名分别存放各自的数据快照。
切换组时经单一串行队列异步保存，不阻塞服务器主线程 / 区域线程，也不会因多次保存完成顺序不定而用旧快照覆盖新数据；
关服时同步 flush 保证落盘完毕。若存档损坏会自动备份为 `.corrupt-<时间戳>` 后用全新数据重建。
背包物品与药水效果在保存和应用时均深拷贝，避免玩家编辑器与缓存间相互污染。

## 联动

`softdepend: [WorldCore]`，通过 `sh.pcx.worldapi.WorldApi` 服务与 WorldCore 联动（可选，非必需）。
