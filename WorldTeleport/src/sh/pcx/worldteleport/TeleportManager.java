package sh.pcx.worldteleport;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;

/**
 * 传送逻辑（全部参数来自 config.yml）：
 * - 世界出生点：world.getSpawnLocation()
 * - 世界坐标：指定世界 + x,y,z（可带 yaw/pitch），并按配置做 Y 范围限制/钳制
 * - 个人重生点：player.getRespawnLocation()，可按配置回退世界出生点
 * - 延迟、异步传送、世界黑名单均取自配置
 * Folia 下玩家传送统一走 player.getScheduler()/teleportAsync。
 */
public class TeleportManager {

    private final Plugin plugin;

    public TeleportManager(Plugin plugin) { this.plugin = plugin; }

    private FileConfiguration cfg() { return ((JavaPlugin) plugin).getConfig(); }

    private World resolveWorld(String name) {
        World w = Bukkit.getWorld(name);
        if (w != null) return w;
        // 命名空间世界兜底
        try { w = Bukkit.getWorld(org.bukkit.NamespacedKey.fromString(name)); if (w != null) return w; }
        catch (Exception ignored) { }
        for (World world : Bukkit.getWorlds()) if (world.getName().equalsIgnoreCase(name)) return world;
        return null;
    }

    /** 供命令层区分“世界不存在”与“世界被禁止” */
    public boolean worldExists(String name) { return resolveWorld(name) != null; }

    /** 世界是否位于配置黑名单（大小写不敏感） */
    public boolean isWorldBlacklisted(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        for (String s : cfg().getStringList("settings.blacklist-worlds"))
            if (s.toLowerCase(Locale.ROOT).equals(n)) return true;
        return false;
    }

    public double minY() { return cfg().getDouble("settings.coords-min-y", -64D); }
    public double maxY() { return cfg().getDouble("settings.coords-max-y", 320D); }

    /** 传送执行延迟（tick），来自 settings.apply-delay-ticks */
    private long delay() { return Math.max(0L, cfg().getLong("settings.apply-delay-ticks", 1L)); }

    private void schedule(Player p, Runnable task, Runnable fallback) {
        p.getScheduler().execute(plugin, task, fallback, delay());
    }

    /** use-teleport-async=true 用 teleportAsync，否则用同步 teleport（仍在 Folia 玩家调度线程内） */
    private void teleport(Player p, Location dest) {
        if (cfg().getBoolean("settings.use-teleport-async", true)) p.teleportAsync(dest);
        else p.teleport(dest);
    }

    /** 传送到世界出生点 */
    public boolean toWorldSpawn(Player p, String worldName) {
        World w = resolveWorld(worldName);
        if (w == null || p == null || isWorldBlacklisted(w.getName())) return false;
        final Location dest = w.getSpawnLocation();
        schedule(p, () -> teleport(p, dest), null);
        return true;
    }

    /** 传送到世界坐标（Y 越界按配置钳制或拒绝） */
    public boolean toCoords(Player p, String worldName, double x, double y, double z, Float yaw, Float pitch) {
        World w = resolveWorld(worldName);
        if (w == null || p == null || isWorldBlacklisted(w.getName())) return false;
        double lo = minY(), hi = maxY();
        double yy = y;
        if (yy < lo || yy > hi) {
            if (!cfg().getBoolean("settings.coords-clamp-to-world", true)) return false;
            yy = Math.max(lo, Math.min(hi, yy));
        }
        final Location dest = new Location(w, x, yy, z,
                yaw == null ? p.getLocation().getYaw() : yaw,
                pitch == null ? p.getLocation().getPitch() : pitch);
        schedule(p, () -> teleport(p, dest), null);
        return true;
    }

    /** 传送到玩家个人重生点（床/重生锚）；未设置时按 respawn-fallback-spawn 决定是否回退 */
    public boolean toRespawn(Player p) {
        if (p == null) return false;
        boolean fallbackOn = cfg().getBoolean("settings.respawn-fallback-spawn", true);
        final Location dest = p.getRespawnLocation();
        if (dest == null && !fallbackOn) return false;
        final Location fallback = p.getWorld().getSpawnLocation();
        final Location target = dest != null ? dest : fallback;
        if (isWorldBlacklisted(target.getWorld().getName())) return false;
        schedule(p, () -> teleport(p, target), () -> teleport(p, fallback));
        return true;
    }

    /** 设置个人重生点 */
    public boolean setRespawn(Player p, Location loc) {
        if (p == null || loc == null || isWorldBlacklisted(loc.getWorld().getName())) return false;
        schedule(p, () -> p.setRespawnLocation(loc, true), null);
        return true;
    }
}
