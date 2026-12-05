package sh.pcx.worldisolation;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 玩家隔离数据仓库：每个玩家 UUID 一个 data.yml，内部按"组名"存放各自的 GroupData。
 *
 * 线程与持久化设计（Folia 安全）：
 * - activeGroups / cache / pendingWrites 均为 ConcurrentHashMap，允许多区域线程并发访问。
 * - 写操作串行化：save() 只把"最新快照"放进 pendingWrites（后来的覆盖先来的，天然合并），
 *   由单一异步 drain 任务顺序写盘，杜绝多个异步任务乱序覆盖。
 * - 关服时 flushAll() 同步把 cache + pendingWrites 全部写盘（不依赖会被取消的调度任务）。
 * - 周期性自动保存：在线玩家的当前组状态定时 capture + save，防 crash/断电丢进度。
 */
public final class PlayerDataStore {

    private final JavaPlugin plugin;
    private final IsolationConfig config;
    private final File dir;

    /** uuid -> 该玩家当前激活的组名（小写） */
    private final Map<UUID, String> activeGroups = new ConcurrentHashMap<>();
    /** uuid -> 该玩家已加载的各组数据快照（内存缓存） */
    private final Map<UUID, Map<String, GroupData>> cache = new ConcurrentHashMap<>();
    /** uuid -> 待写盘的最新快照（后来的覆盖先来的） */
    private final Map<UUID, Map<String, GroupData>> pendingWrites = new ConcurrentHashMap<>();

    /** 保证同一文件的写操作互斥（异步 drain 与关服同步 flush 之间） */
    private final ReentrantLock ioLock = new ReentrantLock();
    /** 保证同时只有一个 drain 任务在跑 */
    private final java.util.concurrent.atomic.AtomicBoolean writeScheduled =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private ScheduledTask autosaveTask;

    public PlayerDataStore(JavaPlugin plugin, IsolationConfig config) {
        this.plugin = plugin;
        this.config = config;
        this.dir = new File(plugin.getDataFolder(), "playerdata");
        try {
            if (!dir.exists() && !dir.mkdirs()) {
                plugin.getLogger().warning("无法创建玩家数据目录: " + dir.getAbsolutePath());
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("创建玩家数据目录失败: " + ex.getMessage());
        }
    }

    private File file(UUID uuid) {
        return new File(dir, uuid.toString() + ".yml");
    }

    // ---------- 当前激活组 ----------
    public String activeGroup(UUID uuid) {
        return activeGroups.get(uuid);
    }

    public void setActiveGroup(UUID uuid, String group) {
        if (uuid == null || group == null) return;
        activeGroups.put(uuid, group.toLowerCase(Locale.ROOT));
    }

    // ---------- 玩家进入某组：切换数据 ----------
    /**
     * 玩家从 fromGroup 切换到 toGroup（调用方须在玩家所属区域线程执行）：
     * 1. 若缓存为空先从磁盘加载（防止 join 延迟任务未执行时丢数据）；
     * 2. 旧组捕获当前状态并暂存；
     * 3. 新组取已有快照（无则按配置 fresh 或保持当前状态）并应用；
     * 4. 标记写盘（串行化）。
     */
    public void switchGroup(Player p, String fromGroup, String toGroup) {
        if (p == null || fromGroup == null || toGroup == null) return;
        fromGroup = fromGroup.toLowerCase(Locale.ROOT);
        toGroup = toGroup.toLowerCase(Locale.ROOT);
        if (fromGroup.equals(toGroup)) return; // 同组内（主世界/下界/末地互通）不切换

        UUID uuid = p.getUniqueId();
        Map<String, GroupData> data = cache.get(uuid);
        if (data == null) {
            data = load(uuid); // 兜底：缓存缺失时从磁盘加载
            cache.put(uuid, data);
        }

        // 旧组：捕获当前状态（深拷贝由 GroupData.capture 内部完成）
        try {
            data.put(fromGroup, GroupData.capture(p));
        } catch (Exception ex) {
            plugin.getLogger().warning("捕获旧组数据失败(" + p.getName() + "/" + fromGroup + "): " + ex.getMessage());
        }

        // 新组：取已有快照；没有则按配置决定初始值
        GroupData next = data.get(toGroup);
        if (next == null) {
            if (config.cfg().getBoolean("settings.fresh-on-first-visit", true)) {
                next = GroupData.fresh(config);
            } else {
                next = GroupData.capture(p);
            }
            data.put(toGroup, next);
        }
        try {
            next.applyTo(p, config);
        } catch (Exception ex) {
            plugin.getLogger().warning("应用新组数据失败(" + p.getName() + "/" + toGroup + "): " + ex.getMessage());
        }

        activeGroups.put(uuid, toGroup);
        save(uuid, data);
        if (config.debug()) {
            plugin.getLogger().info("玩家 " + p.getName() + " 切换数据组: " + fromGroup + " -> " + toGroup);
        }
    }

    /**
     * 玩家进服：加载其激活组数据并应用。
     *
     * 关键安全性：Bukkit 在 PlayerJoinEvent 之前已把原生 world/players/data/{uuid}.dat
     * 中的背包/末影箱/经验等加载进玩家对象。若本插件尚无该玩家存档（全新安装或首次接管），
     * 必须原样继承这份状态（capture 当前），绝不能生成空背包覆盖——否则会清空玩家 .dat 里的
     * 所有物品，这正是"一进服背包全没"的根因。
     * fresh-on-first-visit 只影响"已接管玩家切换到尚无数据的新组"时的初始状态，不用于首次进服。
     */
    public void onJoin(Player p, String group) {
        if (p == null || group == null) return;
        group = group.toLowerCase(Locale.ROOT);
        UUID uuid = p.getUniqueId();
        Map<String, GroupData> data = load(uuid);
        boolean firstTakeover = data.isEmpty(); // 插件首次接管该玩家（没有任何存档）
        if (firstTakeover) data = new LinkedHashMap<>();
        cache.put(uuid, data);

        GroupData d = data.get(group);
        if (d == null) {
            // 首次接管：继承玩家当前状态（= 原生 .dat 的完整背包），绝不 fresh 空数据覆盖。
            if (firstTakeover) {
                d = GroupData.capture(p);
                plugin.getLogger().info("玩家 " + p.getName() + " 首次接管，已继承原背包/状态（组 " + group + "），未清空任何物品");
            } else if (config.cfg().getBoolean("settings.fresh-on-first-visit", true)) {
                d = GroupData.fresh(config);
            } else {
                d = GroupData.capture(p);
            }
            data.put(group, d);
            save(uuid, data);
        }
        // 已有存档时才应用；首次接管时当前状态已是权威数据，无需 apply（apply 也无副作用）。
        try {
            d.applyTo(p, config);
        } catch (Exception ex) {
            plugin.getLogger().warning("进服应用隔离数据失败(" + p.getName() + "): " + ex.getMessage());
        }
        activeGroups.put(uuid, group);
    }

    /** 玩家退出：捕获当前状态到激活组并标记落盘（缓存保留至落盘完成）。 */
    public void onQuit(Player p) {
        if (p == null) return;
        UUID uuid = p.getUniqueId();
        String group = activeGroups.get(uuid);
        if (group == null) return;
        Map<String, GroupData> data = cache.get(uuid);
        if (data == null) data = load(uuid);
        try {
            data.put(group, GroupData.capture(p));
        } catch (Exception ex) {
            plugin.getLogger().warning("退出捕获数据失败(" + p.getName() + "): " + ex.getMessage());
        }
        activeGroups.remove(uuid);
        save(uuid, data);
        // 不在此处立即清缓存：缓存用于快速重连，待落盘完成后由 drain 清理。
    }

    // ---------- 磁盘读写 ----------
    /** 读取玩家数据；任何异常都返回空 map 并把坏档改名备份，绝不冒泡到事件线程。 */
    private Map<String, GroupData> load(UUID uuid) {
        Map<String, GroupData> out = new LinkedHashMap<>();
        File f = file(uuid);
        if (!f.exists()) return out;
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(f);
            ConfigurationSection sec = yaml.getConfigurationSection("groups");
            if (sec == null) return out;
            for (String g : sec.getKeys(false)) {
                try {
                    ConfigurationSection gs = sec.getConfigurationSection(g);
                    GroupData d = GroupData.fromSection(gs);
                    if (d != null) out.put(g.toLowerCase(Locale.ROOT), d);
                } catch (Exception ex) {
                    plugin.getLogger().warning("跳过损坏的隔离组数据(" + uuid + "/" + g + "): " + ex.getMessage());
                }
            }
        } catch (IOException | InvalidConfigurationException | RuntimeException ex) {
            plugin.getLogger().warning("读取隔离数据失败(" + f.getName() + "): " + ex.getMessage());
            backupCorrupt(f);
        }
        return out;
    }

    private void backupCorrupt(File f) {
        try {
            File bak = new File(dir, f.getName() + ".corrupt-" + System.currentTimeMillis());
            if (f.renameTo(bak)) plugin.getLogger().warning("已备份损坏文件为 " + bak.getName());
        } catch (Exception ignored) { }
    }

    /** 标记保存：只保留每个 uuid 的最新快照，由单一异步任务顺序写盘。 */
    private void save(UUID uuid, Map<String, GroupData> data) {
        if (uuid == null || data == null) return;
        Map<String, GroupData> snapshot = new LinkedHashMap<>();
        for (Map.Entry<String, GroupData> e : data.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) snapshot.put(e.getKey(), e.getValue());
        }
        pendingWrites.put(uuid, snapshot); // 覆盖旧快照，天然合并
        scheduleWrite();
    }

    private void scheduleWrite() {
        if (pendingWrites.isEmpty()) return;
        if (!writeScheduled.compareAndSet(false, true)) return; // 已有任务在跑
        try {
            Bukkit.getAsyncScheduler().runNow(plugin, task -> drainWrites());
        } catch (Exception ex) {
            writeScheduled.set(false);
            plugin.getLogger().warning("调度隔离数据落盘失败: " + ex.getMessage());
        }
    }

    /** 单一异步任务：顺序写出所有待写快照；期间新增的写入会在下一轮处理。 */
    private void drainWrites() {
        try {
            int guard = 0;
            while (!pendingWrites.isEmpty() && guard++ < 1000) {
                for (Map.Entry<UUID, Map<String, GroupData>> entry : new ArrayList<>(pendingWrites.entrySet())) {
                    UUID pendingUuid = entry.getKey();
                    // remove(key,value) 返回 boolean：仅当该条目未被新值替换时移除成功
                    if (!pendingWrites.remove(pendingUuid, entry.getValue())) continue; // 已被更新，下一轮写新值
                    writeFile(pendingUuid, entry.getValue());
                }
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("落盘隔离数据异常: " + ex.getMessage());
        } finally {
            writeScheduled.set(false);
            if (!pendingWrites.isEmpty()) scheduleWrite();
        }
    }

    /** 实际写文件（互斥保护，必须在异步线程或关服同步 flush 中调用）。 */
    private void writeFile(UUID uuid, Map<String, GroupData> snapshot) {
        ioLock.lock();
        try {
            File f = file(uuid);
            YamlConfiguration yaml = new YamlConfiguration();
            for (Map.Entry<String, GroupData> e : snapshot.entrySet()) {
                try {
                    yaml.set("groups." + e.getKey(), e.getValue().serialize());
                } catch (Exception ex) {
                    plugin.getLogger().warning("序列化隔离数据失败(" + uuid + "/" + e.getKey() + "): " + ex.getMessage());
                }
            }
            try {
                yaml.save(f);
            } catch (IOException ex) {
                plugin.getLogger().warning("保存隔离数据失败 " + f.getName() + ": " + ex.getMessage());
            }
        } finally {
            ioLock.unlock();
        }
    }

    /** 关服同步落盘：不依赖调度器，把缓存与待写快照全部写入磁盘。 */
    public void flushAll() {
        try {
            // 1) 先把待写队列落盘
            for (Map.Entry<UUID, Map<String, GroupData>> e : new ArrayList<>(pendingWrites.entrySet())) {
                Map<String, GroupData> snapshot = pendingWrites.remove(e.getKey());
                if (snapshot != null) writeFile(e.getKey(), snapshot);
            }
            // 2) 再写缓存（含尚未标记保存的最新状态）
            for (Map.Entry<UUID, Map<String, GroupData>> e : cache.entrySet()) {
                writeFile(e.getKey(), e.getValue());
            }
            cache.clear();
            activeGroups.clear();
        } catch (Exception ex) {
            plugin.getLogger().warning("关服落盘异常: " + ex.getMessage());
        }
    }

    // ---------- 周期性自动保存 ----------
    /** 启动自动保存；间隔由 settings.autosave-interval-minutes 配置（<=0 关闭）。 */
    public void startAutosave() {
        int minutes = config.cfg().getInt("settings.autosave-interval-minutes", 5);
        if (minutes <= 0) return;
        long ticks = Math.max(20L, minutes * 60L * 20L);
        try {
            autosaveTask = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    try {
                        final UUID uuid = p.getUniqueId();
                        final String group = activeGroups.get(uuid);
                        if (group == null) continue;
                        // 捕获玩家状态必须在所属实体线程
                        p.getScheduler().execute(plugin, () -> {
                            if (!p.isOnline()) return;
                            Map<String, GroupData> data = cache.get(uuid);
                            if (data == null) return;
                            try {
                                data.put(group, GroupData.capture(p));
                                save(uuid, data);
                            } catch (Exception ex) {
                                plugin.getLogger().warning("自动保存捕获失败(" + p.getName() + "): " + ex.getMessage());
                            }
                        }, null, 0);
                    } catch (Exception ex) {
                        plugin.getLogger().warning("自动保存玩家异常: " + ex.getMessage());
                    }
                }
            }, ticks, ticks);
            if (config.debug()) plugin.getLogger().info("隔离数据自动保存已启动，间隔 " + minutes + " 分钟");
        } catch (Exception ex) {
            plugin.getLogger().warning("启动自动保存失败: " + ex.getMessage());
        }
    }

    public void stopAutosave() {
        if (autosaveTask != null) {
            try { autosaveTask.cancel(); } catch (Exception ignored) { }
            autosaveTask = null;
        }
    }

    // ---------- 管理操作 ----------
    /** 丢弃某玩家在指定组的数据（下次进入将重新初始化）。 */
    public void resetGroup(UUID uuid, String group) {
        if (uuid == null || group == null) return;
        Map<String, GroupData> data = cache.get(uuid);
        boolean fromDisk = data == null;
        if (fromDisk) data = load(uuid);
        data.remove(group.toLowerCase(Locale.ROOT));
        if (fromDisk) cache.put(uuid, data);
        save(uuid, data);
    }

    /** 读取玩家某组数据，供 /wi inspect 查看统计。 */
    public GroupData peek(UUID uuid, String group) {
        if (uuid == null || group == null) return null;
        Map<String, GroupData> data = cache.get(uuid);
        if (data == null) data = load(uuid);
        return data.get(group.toLowerCase(Locale.ROOT));
    }

    /** 列出玩家所有已存数据的组名。 */
    public List<String> savedGroups(UUID uuid) {
        if (uuid == null) return new ArrayList<>();
        Map<String, GroupData> data = cache.get(uuid);
        if (data == null) data = load(uuid);
        return new ArrayList<>(data.keySet());
    }
}
