# WorldSuite — Folia 26.3 多世界插件套件

一套为 **Folia 26.3 / Paper 1.21+** 编写的多世界管理插件，全部中文化、全参数可配置、原生 Folia 线程安全。

包含 6 个互相独立的插件，可单独使用，也可配合 `WorldCore` 暴露的 `WorldApi` 联动。

> **普通玩家默认只有 `/wt` 传送权限**；其余管理命令默认仅 OP 可用（可在各自 `config.yml` 中调整）。

---

## 目录

- [插件一览](#插件一览)
- [快速开始](#快速开始)
- [权限说明](#权限说明)
- [命令总览](#命令总览)
- [插件详解](#插件详解)
  - [WorldCore — 世界核心](#worldcore--世界核心)
  - [WorldRules — 每世界规则](#worldrules--每世界规则)
  - [WorldTeleport — 传送](#worldteleport--传送)
  - [WorldPacks — 多包叠加资源包](#worldpacks--多包叠加资源包)
  - [WorldDataPacks — 每世界数据包](#worlddatapacks--每世界数据包)
  - [WorldDimensions — 世界维度开关](#worlddimensions--世界维度开关)
- [WorldApi 跨插件调用](#worldapi-跨插件调用)
- [许可协议](#许可协议)

---

## 插件一览

| 插件 | 命令 | 默认权限 | 作用 |
| --- | --- | --- | --- |
| WorldCore | `/wc` | OP | 世界创建/导入/加载/卸载/删除/别名/传送 GUI，暴露 WorldApi |
| WorldRules | `/wr` | OP | 每个世界的游戏模式、难度、刷怪上限/频率、世界边界、全部 gamerule |
| WorldTeleport | `/wt` | **全员** | 世界出生点/世界坐标/个人重生点传送，兼容菜单 `command:` 调用 |
| WorldPacks | `/wp` | OP | 每世界资源包，**支持一个世界叠加下发多个包并合并生效** |
| WorldDataPacks | `/wdp` | OP | 每世界数据包，从 `datapacks-library` 库启用/禁用 |
| WorldDimensions | `/wdim` | OP | 按世界名开关维度进入（主世界/下界/末地/自定义），仅拦进入不清空玩家 |

全部插件标注 `api-version: '1.21'`、`folia-supported: true`，仅依赖服务端 API，无第三方依赖。

---

## 权限说明

| 权限节点 | 默认 | 说明 |
| --- | --- | --- |
| `worldcore.use` | op | 使用 `/wc` |
| `worldcore.admin` | op | 创建/卸载/删除世界 |
| `worldrules.use` | op | 使用 `/wr` |
| `worldrules.dimension.bypass` | op | 无视维度进入限制（可被 config 中的玩家名白名单替代） |
| `worldteleport.use` | **true** | 使用 `/wt`（所有玩家默认可用） |
| `worldteleport.admin` | op | 传送管理（预留） |
| `worldteleport.bypass.cooldown` | op | 绕过传送冷却（权限名可在 config 中改） |
| `worldpacks.use` | op | 使用 `/wp` |
| `worlddatapacks.use` | op | 使用 `/wdp` |
| `worlddimensions.use` | op | 使用 `/wdim` |
| `worlddimensions.bypass` | op | 无视维度关闭限制，自由进入已关闭的世界 |

命令节点均已在 `plugin.yml` 中绑定 `permission` 字段，权限真实生效，不是摆设。

---

## 命令总览

| 命令 | 子命令 |
| --- | --- |
| `/wc` | `list` · `create <名> [环境] [种子] [生成器]` · `import <名>` · `unload <世界> [nosave]` · `delete <世界> --confirm` · `alias set <世界> <别名>` · `tp <世界>` · `reload` |
| `/wr` | `set <世界> <规则键> <值>` · `get <世界> <规则键>` · `keys` · `apply <世界>` · `list` · `example <世界>` · `reload` |
| `/wt` | `spawn [世界] [玩家名]` · `coords <世界> <x> <y> <z> [yaw] [pitch] [玩家名]` · `respawn` · `setrespawn` · `input` |
| `/wp` | `set <世界> <序号> <URL> [hash] [提示]` · `remove <世界> <序号>` · `default <URL> [hash] [提示]` · `list` · `apply <世界>` · `reload` |
| `/wdp` | `list <世界>` · `lib` · `enable <世界> <数据包>` · `disable <世界> <数据包>` · `reloadhint` |
| `/wdim` | `on <世界>` · `off <世界>` · `toggle <世界>` · `list` · `reload` |

所有命令直接执行（无参数）时，玩家会打开图形化 GUI，控制台会显示帮助文本。

---

## 插件详解

### WorldCore — 世界核心

世界管理基础插件，其它插件以 `softdepend` 方式可选依赖它。

**命令**

| 子命令 | 说明 |
| --- | --- |
| `/wc`（无参） | 打开世界传送 GUI（54 格，点击世界即传送） |
| `/wc list` | 列出所有已加载世界 |
| `/wc create <名> [环境] [种子] [生成器]` | 创建新世界 |
| `/wc import <名>` | 导入已有世界文件夹 |
| `/wc unload <世界> [nosave]` | 卸载世界（可指定不保存） |
| `/wc delete <世界> --confirm` | 删除世界（必须带 `--confirm` 二次确认） |
| `/wc alias set <世界> <别名>` | 设置世界别名 |
| `/wc tp <世界>` | 传送到指定世界 |
| `/wc reload` | 重载配置与别名 |

**配置分组**（`config.yml`）

| 分组 | 说明 |
| --- | --- |
| `settings` | 30 项：主世界名、默认环境/种子/生成器、白黑名单、最大世界数、保护世界、卸载时玩家转移、启动加载、GUI 标题/行数/材质/槽位等 |
| `messages` | 32 条：全部提示语与帮助文本（支持 `&` 颜色码） |

---

### WorldRules — 每世界规则

为**每个世界**独立设置上百项规则，进服/切世界自动应用，也可用 GUI 逐项编辑并立即生效。

**命令**

| 子命令 | 说明 |
| --- | --- |
| `/wr`（无参） | 打开规则 GUI：世界 → 分类 → 配置项 三级菜单 |
| `/wr set <世界> <规则键> <值>` | 设置规则并立即应用 |
| `/wr get <世界> <规则键>` | 查询规则值 |
| `/wr keys` | 列出全部可配置项 |
| `/wr apply <世界>` | 立即应用该世界全部规则 |
| `/wr list` | 列出已配置规则的世界 |
| `/wr example <世界>` | 生成完整示例规则 |
| `/wr reload` | 重载配置 |

**规则分类**（`rules.yml`，每项通过统一 `RuleDef` 描述）

| 分类 | 代表项 |
| --- | --- |
| 基础 | `gamemode`、`difficulty`、`pvp`、`spawn-x/y/z/yaw` |
| 时间天气 | `time`、`full-time`、`weather`、`weather-duration`、`thunder-duration`、`clear-weather-duration` |
| 刷怪上限 | 每种 `SpawnCategory` 的 `limit-*`（怪物/动物/水下/环境/美西螈等） |
| 刷怪频率 | 每种 `SpawnCategory` 的 `ticks-*` |
| 世界边界 | `border-size`、`border-center-x/z`、`border-damage`、`border-buffer`、`border-warning-distance/time` |
| 高级 | `auto-save`、`hardcore`、`keep-spawn-in-memory`、`allow-monster-spawning`、`spawn-flags-*`、`void-damage-*` |
| 游戏规则 | **动态枚举全部 gamerule**（服务端有哪些就能配哪些） |

**全局配置**（`config.yml`，`settings` 下 11 项）

| 键 | 默认 | 说明 |
| --- | --- | --- |
| `apply-on-join` | true | 进服时自动应用规则 |
| `apply-on-world-change` | true | 切世界时自动应用规则 |
| `apply-delay-ticks` | 1 | 应用延迟（tick），避免与进服事件冲突 |
| `only-configured-worlds` | true | 只处理已配置规则的世界 |
| `skip-worlds` | `['']` | 永不应用规则的世界内部名列表 |
| `apply-gamemode` | true | 是否应用游戏模式 |
| `notify-player` | false | 应用后是否提示玩家 |
| `notify-player-message` | `&a已进入世界 &f{world}&a，规则已应用` | 提示内容 |
| `debug-logging` | false | 记录每条规则应用结果（排错用） |
| `apply-immediately-on-set` | true | `/wr set` 后立即应用 |
| `gui-page-size` | 36 | GUI 每页条数（9 的倍数） |

**维度进入控制**（`config.yml`，`dimension-control` 段，默认关闭）

阻止玩家进入指定维度（如末地/下界）或指定世界；违规仅**取消进入并提示**，不强制传送。
拥有 `worldrules.dimension.bypass` 权限（默认 OP）或位于玩家名白名单者可无视限制。已在被禁维度内的玩家在该维度内部传送不受阻拦，避免卡死。

| 键 | 默认 | 说明 |
| --- | --- | --- |
| `enabled` | false | 是否启用（默认关闭，不影响现有行为） |
| `blocked-environments` | `[THE_END]` | 禁止进入的维度，可多选 `NORMAL/NETHER/THE_END/CUSTOM` |
| `blocked-worlds` | `[]` | 按世界内部名精确禁止 |
| `allowed-worlds` | `[]` | 例外白名单（优先级最高） |
| `bypass-permission` | `worldrules.dimension.bypass` | 可绕过限制的权限节点 |
| `player-whitelist` | `[]` | 可绕过限制的玩家名（忽略大小写） |
| `check-causes` | `[]` | 只拦截列出的传送原因；留空 = 全部 |
| `deny-message` | `&c你无权进入 &e{world} &c（{env} 维度）` | 阻止提示（`{world}`/`{env}` 占位符） |
| `notify-on-join` | true | 登录时若已在受限维度是否发提示 |
| `join-message` | `&e你当前处于受限维度 &f{world}&e，请联系管理员` | 登录提示 |

---

### WorldTeleport — 传送

世界出生点 / 世界坐标 / 个人重生点传送，全部功能都有纯命令形式，可被菜单插件（如 uxmEssentials）用 `command:wt spawn <世界>` 调用。

**命令**

| 子命令 | 说明 |
| --- | --- |
| `/wt`（无参） | 打开传送 GUI |
| `/wt spawn [世界] [玩家名]` | 传送到世界出生点（可指定目标玩家） |
| `/wt coords <世界> <x> <y> <z> [yaw] [pitch] [玩家名]` | 传送到坐标 |
| `/wt respawn` | 传送到个人重生点 |
| `/wt setrespawn` | 将个人重生点设为当前位置 |
| `/wt input` | 通过聊天输入坐标 |

**配置分组**（`config.yml`）

| 分组 | 说明 |
| --- | --- |
| `settings` | 传送延迟（tick）、异步开关、Y 坐标上下限（默认 -64~320）、世界黑名单、ASCII 占位符等 |
| `permissions` | 是否允许 `setrespawn`、是否允许坐标传送、重生点是否限制同世界等开关 |
| `cooldown` | 冷却时长与 `worldteleport.bypass.cooldown` 绕过权限名 |
| `gui` | GUI 标题/行数/材质/环境等 |
| `messages` | 22 条提示语与帮助文本 |

---

### WorldPacks — 多包叠加资源包

仅支持外部 **HTTP/HTTPS** 链接的资源包管理插件（不做本地托管、不做 zip 合并）。一个世界可配置多个资源包，进服/切世界时**同时叠加下发**，各包内容合并生效、互不覆盖。

**多包叠加说明**

- 传统 `setResourcePack` 是单包 API，后发的包会覆盖先发的包。本插件使用 Paper 的**多包 API**：
  - `addResourcePack(UUID, url, byte[] hash, prompt, force)` — 以稳定 UUID 标识每个包，多个包同时生效；
  - `removeResourcePack(UUID)` — 切世界/退出时精确移除旧世界的包。
- 每个包由 `url|hash` 派生的稳定 UUID 标识；切换世界时先移除本插件之前添加的全部包，再叠加新世界配置的包 + 默认包，因此**切来切去不会残留也不会丢失**。
- SHA1 校验：40 位十六进制字符串转为 20 字节传入；留空则客户端不校验。
- URL 仅允许 `http://` / `https://`，可配置白/黑名单正则、每世界包数上限、全局提示语。

**命令**

| 子命令 | 说明 |
| --- | --- |
| `/wp`（无参） | 打开资源包 GUI |
| `/wp set <世界> <序号> <URL> [hash] [提示]` | 设置某世界的第 N 个资源包（序号用于叠加与排序） |
| `/wp remove <世界> <序号>` | 移除某世界的第 N 个资源包 |
| `/wp default <URL> [hash] [提示]` | 设置默认资源包（所有世界叠加） |
| `/wp list` | 列出资源包 |
| `/wp apply <世界>` | 给当前玩家下发某世界的资源包 |
| `/wp reload` | 重载配置 |

**配置分组**（`config.yml`，顶层 14 键 + `materials` + `messages`）

| 分类 | 说明 |
| --- | --- |
| 自动下发 | 进服/切世界自动应用、重连重发、应用延迟、退出清理 |
| 链接与校验 | URL 白黑名单正则、hash 是否必填、每世界包数上限 |
| 去重与记录 | 按 `url|hash` 去重、切世界自动移除旧包 |
| GUI | 标题/行数/材质/槽位 |
| 消息 | 全部提示语 |

---

### WorldDataPacks — 每世界数据包

独立于资源包的数据包管理插件，从服务器根目录的 `datapacks-library/` 库启用/禁用数据包。

**命令**

| 子命令 | 说明 |
| --- | --- |
| `/wdp`（无参） | 打开数据包 GUI |
| `/wdp list <世界>` | 列出世界已启用的数据包 |
| `/wdp lib` | 列出数据包库 |
| `/wdp enable <世界> <数据包>` | 为世界启用数据包 |
| `/wdp disable <世界> <数据包>` | 为世界禁用数据包 |
| `/wdp reloadhint` | 查看重载世界的方法 |

> **注意**：数据包改动需要重载世界才能生效：`/wc unload <世界> nosave` 然后 `/wc create <世界>`。

**配置分组**（`config.yml`）

| 分组 | 说明 |
| --- | --- |
| `general` | 库路径（默认 `datapacks-library`）、自动建库、备份、每世界上限、跳过世界、保护隐藏包 |
| `world-folder-resolver` | 世界文件夹解析方式（冒号转下划线等兜底规则） |
| `formats` | 支持的包格式/后缀 |
| `packs` | 包相关行为 |
| `gui` | GUI 标题/行数/材质 |
| `messages` | 全部提示语 |

---

### WorldDimensions — 世界维度开关

按**世界名**开关各世界的进入权限，专门解决"自定义世界里的下界/末地不想让人进"这类需求。

**核心行为**

- 每个世界独立开关，GUI 中标注维度类型（主世界/下界/末地/自定义），方便识别哪个是自定义世界的下界/末地。
- 关闭后**只阻止进入**：拦截传送、下界传送门、末地传送门/折跃门；已在目标世界内的玩家不受影响，不会被传送或踢出。
- 开关状态写回 `config.yml`，重启后依然生效。
- 拥有 `worlddimensions.bypass` 权限（默认 OP）或位于玩家名白名单者可无视限制。

**命令**

| 子命令 | 说明 |
| --- | --- |
| `/wdim`（无参） | 打开可视化开关 GUI（点击方块图标即可切换） |
| `/wdim on <世界>` | 开启某世界进入权限 |
| `/wdim off <世界>` | 关闭某世界进入权限 |
| `/wdim toggle <世界>` | 切换某世界开关 |
| `/wdim list` | 列出所有世界及开关状态 |
| `/wdim reload` | 重载配置 |

**配置分组**（`config.yml`）

| 分组 | 说明 |
| --- | --- |
| `settings` | 总开关、`disabled-worlds` 关闭列表、绕过权限、白名单、拦截的传送原因、是否显示未加载世界 |
| `gui` | GUI 标题、开/关状态材质 |
| `messages` | 全部提示语与帮助文本 |

---

## WorldApi 跨插件调用

`WorldCore` 通过 `sh.pcx.worldapi.WorldApi` 暴露 13 个接口方法，其它插件可选依赖后调用，实现跨插件世界操作。API 接口与实现已完整匹配。

该接口类同时打包进 `WorldCore`、`WorldRules`、`WorldPacks`、`WorldTeleport`、`WorldDataPacks`、`WorldDimensions` 的 jar 中（放在 `sh/pcx/worldapi/` 下），方便独立编译与调用。

---

## 许可协议

本项目采用 [MIT License](LICENSE) 开源，可自由使用、修改与分发。

---
