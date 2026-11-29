package sh.pcx.worldcore;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import sh.pcx.worldapi.WorldApi;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * 世界管理核心实现（WorldApi）。
 * 设计要点：
 * - 世界名一律取自 Bukkit 内部 API（World.getName()），绝不扫描文件夹猜名字，
 *   避免命名空间世界（server:spawn）与文件夹名（spawn）混淆产生"幽灵世界"。
 * - 所有行为参数均来自 config.yml，经 ConfigHelper 读取，不存在死配置。
 * - 别名大小写敏感性由 settings.case-insensitive-lookup 决定，持久化到 aliases.yml。
 * - 共享状态（别名表）使用 ConcurrentHashMap，适配 Folia 多线程。
 * - 生命周期方法（create/unload/delete/teleport）由调用方在
 *   Bukkit.getGlobalRegionScheduler() 中调用，本体只做同步状态变更。
 * - 保留 WorldApi 全部方法签名，供其它插件经 ServicesManager 使用。
 */
public class WorldManager implements WorldApi {

    private final Plugin plugin;
    private final ConfigHelper cfg;
    private final File aliasesFile;
    /** 别名(按配置决定是否小写) -> 真实世界名；Folia 下共享状态必须线程安全 */
    private final Map<String, String> aliases = new ConcurrentHashMap<>();

    public WorldManager(Plugin plugin) {
        this.plugin = plugin;
        this.cfg = new ConfigHelper(plugin);
        this.aliasesFile = new File(plugin.getDataFolder(), "aliases.yml");
        loadAliases();
    }

    public ConfigHelper config() { return cfg; }

    // ---------- 持久化 ----------
    private void loadAliases() {
        if (!aliasesFile.exists()) return;
        YamlConfiguration cfgFile = YamlConfiguration.loadConfiguration(aliasesFile);
        aliases.clear();
        for (String k : cfgFile.getKeys(false)) {
            String v = cfgFile.getString(k);
            if (v != null && !v.isEmpty()) aliases.put(cfg.key(k), v);
        }
        cfg.debug("已加载别名 " + aliases.size() + " 条");
    }

    public void loadAliasesPublic() { loadAliases(); }

    public void saveAliases() {
        YamlConfiguration cfgFile = new YamlConfiguration();
        for (Map.Entry<String, String> e : aliases.entrySet()) cfgFile.set(e.getKey(), e.getValue());
        try {
            plugin.getDataFolder().mkdirs();
            cfgFile.save(aliasesFile);
        } catch (IOException ex) {
            plugin.getLogger().warning("保存别名失败: " + ex.getMessage());
        }
    }

    // ---------- 主世界（settings.main-world + 兜底） ----------
    /** 主世界对象：优先取配置 main-world，否则服务器默认世界（列表第一个）。 */
    public World mainWorld() {
        String configured = cfg.getString("settings.main-world", "");
        if (!configured.trim().isEmpty()) {
            World w = getWorld(configured);
            if (w != null) return w;
        }
        List<World> worlds = Bukkit.getWorlds();
        return worlds.isEmpty() ? null : worlds.get(0);
    }

    @Override
    public String getMainWorldName() {
        World w = mainWorld();
        return w == null ? null : w.getName();
    }

    // ---------- 世界名解析 ----------
    @Override
    public String resolveName(String nameOrAlias) {
        if (nameOrAlias == null) return null;
        String real = aliases.get(cfg.key(nameOrAlias));
        if (real != null) return real;
        // 精确匹配真实世界名（按配置决定是否大小写不敏感）——兼容命名空间世界
        for (String w : listWorlds()) if (cfg.same(w, nameOrAlias)) return w;
        return nameOrAlias;
    }

    @Override
    public List<String> listWorlds() {
        List<String> out = new ArrayList<>();
        for (World w : Bukkit.getWorlds()) out.add(w.getName());
        return out;
    }

    @Override
    public World getWorld(String nameOrAlias) {
        if (nameOrAlias == null) return null;
        String real = resolveName(nameOrAlias);
        World w = Bukkit.getWorld(real);
        if (w != null) return w;
        // 命名空间世界回退：Bukkit.getWorld(String) 对 "server:spawn" 有时不认，按 NamespacedKey 再试
        try {
            w = Bukkit.getWorld(org.bukkit.NamespacedKey.fromString(real));
            if (w != null) return w;
        } catch (Exception ignored) { }
        for (World world : Bukkit.getWorlds()) if (cfg.same(world.getName(), real)) return world;
        return null;
    }

    /** 世界是否存在于磁盘（供 import 判断 create-world-on-import）。 */
    public boolean worldFolderExists(String name) {
        String real = resolveName(name);
        File container = Bukkit.getWorldContainer();
        if (container == null) return false;
        File dir = new File(container, real.replace(':', '_'));
        return dir.isDirectory() || new File(container, real).isDirectory();
    }

    // ---------- 别名 ----------
    @Override
    public void setAlias(String world, String alias) {
        if (world == null || alias == null || alias.isEmpty()) return;
        aliases.put(cfg.key(alias), world);
        saveAliases();
    }

    @Override
    public void removeAlias(String alias) {
        if (alias == null) return;
        aliases.remove(cfg.key(alias));
        saveAliases();
    }

    @Override
    public Map<String, String> getAliases() {
        return new LinkedHashMap<>(aliases);
    }

    // ---------- 世界生命周期 ----------
    /**
     * 创建/导入/加载世界。空参数时套用 config.yml 中的 default-* 值。
     * 检查 allowed-worlds / blocked-worlds / max-worlds。
     */
    public World createWorld(String name, String environment, Long seed, String generator) {
        if (name == null || name.trim().isEmpty()) return null;
        World existing = getWorld(name);
        if (existing != null) return existing;
        if (!cfg.isWorldAllowed(name)) {
            cfg.debug("世界 " + name + " 被白/黑名单拒绝加载");
            return null;
        }
        int max = cfg.getInt("settings.max-worlds", 0);
        if (max > 0 && Bukkit.getWorlds().size() >= max) {
            cfg.debug("已达世界数量上限 " + max + "，拒绝创建 " + name);
            return null;
        }
        WorldCreator creator = new WorldCreator(name);
        String env = (environment == null || environment.isEmpty())
                ? cfg.getString("settings.default-environment", "NORMAL") : environment;
        try {
            creator.environment(World.Environment.valueOf(env.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ignored) { }
        Long actualSeed = seed;
        if (actualSeed == null) {
            String raw = cfg.getString("settings.default-seed", "").trim();
            if (!raw.isEmpty()) {
                try { actualSeed = Long.parseLong(raw); }
                catch (NumberFormatException ignored) { cfg.debug("default-seed 不是有效数字: " + raw); }
            }
        }
        if (actualSeed != null) creator.seed(actualSeed);
        String gen = (generator == null || generator.isEmpty())
                ? cfg.getString("settings.default-generator", "") : generator;
        if (!gen.trim().isEmpty()) creator.generator(gen);
        World created = creator.createWorld();
        cfg.debug((created == null ? "创建失败: " : "已创建/加载: ") + name);
        return created;
    }

    @Override
    public World createWorld(String name, String environment, Long seed) {
        return createWorld(name, environment, seed, null);
    }

    /** 卸载世界：受保护世界/主世界拒绝；按配置传送玩家、选择目标世界与是否保存。 */
    @Override
    public boolean unloadWorld(String name, boolean save) {
        World w = getWorld(name);
        if (w == null) return false;
        if (cfg.isProtected(w.getName(), getMainWorldName())) {
            cfg.debug("世界 " + w.getName() + " 受保护，拒绝卸载");
            return false;
        }
        boolean teleport = cfg.getBoolean("settings.teleport-on-unload", true);
        if (teleport && !w.getPlayers().isEmpty()) {
            World target = mainWorld();
            String targetName = cfg.getString("settings.unload-target-world", "").trim();
            if (!targetName.isEmpty()) {
                World configured = getWorld(targetName);
                if (configured != null && !configured.equals(w)) target = configured;
            }
            if (target != null && !target.equals(w)) {
                Location spawn = target.getSpawnLocation();
                for (Player p : new ArrayList<>(w.getPlayers())) {
                    final Location dest = spawn;
                    // Folia：同步 teleport() 会抛 UnsupportedOperationException，
                    // 必须用 teleportAsync()；调度到玩家所属区域线程执行
                    p.getScheduler().execute(plugin, () -> p.teleportAsync(dest), null, 1L);
                }
            }
        }
        boolean actualSave = save || cfg.getBoolean("settings.unload-save", true);
        cfg.debug("卸载世界 " + w.getName() + "（保存=" + actualSave + "）");
        return Bukkit.unloadWorld(w, actualSave);
    }

    /** 删除世界文件夹：必须先卸载；受保护世界与主世界拒绝。 */
    @Override
    public boolean deleteWorld(String name) {
        String real = resolveName(name);
        if (getWorld(real) != null) return false; // 必须先卸载
        if (cfg.isProtected(real, getMainWorldName())) {
            cfg.debug("世界 " + real + " 受保护，拒绝删除");
            return false;
        }
        File container = Bukkit.getWorldContainer();
        if (container == null) return false;
        // 命名空间 world server:spawn 对应文件夹 spawn（冒号 -> 下划线）
        File dir = new File(container, real.replace(':', '_'));
        if (!dir.isDirectory()) dir = new File(container, real);
        if (!dir.isDirectory()) return false;
        // 主世界文件夹始终禁止删除
        List<World> worlds = Bukkit.getWorlds();
        if (!worlds.isEmpty()) {
            File mainDir = worlds.get(0).getWorldFolder();
            try {
                if (dir.getCanonicalPath().equals(mainDir.getCanonicalPath())) return false;
            } catch (IOException ignored) { }
        }
        cfg.debug("删除世界文件夹: " + dir);
        return deleteRecursively(dir.toPath());
    }

    @Override
    public boolean teleportToWorld(Player player, String name) {
        World w = getWorld(name);
        if (w == null || player == null) return false;
        if (!cfg.isWorldAllowed(w.getName())) return false;
        final Location dest = w.getSpawnLocation();
        // Folia：同步 teleport() 会抛 UnsupportedOperationException，
        // 必须用 teleportAsync()；调度到玩家所属 region 线程执行
        player.getScheduler().execute(plugin, () -> player.teleportAsync(dest), null, 1L);
        return true;
    }

    @Override
    public File getDataFolder() { return plugin.getDataFolder(); }

    // ---------- 工具 ----------
    private boolean deleteRecursively(Path path) {
        if (!Files.exists(path)) return false;
        try (Stream<Path> s = Files.walk(path)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) { }
            });
            return true;
        } catch (IOException ex) {
            plugin.getLogger().warning("删除世界失败 " + path + ": " + ex.getMessage());
            return false;
        }
    }
}
