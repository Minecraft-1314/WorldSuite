package sh.pcx.worldisolation;

import org.bukkit.ChatColor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * WorldIsolation 配置读取层。
 * 设计要点：
 * - 所有 getter 每次从 FileConfiguration 读取最新值（/wi reload 后立即生效），
 *   不缓存可变状态，适配 Folia 多线程（配置对象由 Bukkit 内部保证并发读安全）。
 * - 世界组、组选项均为不可变快照，监听器只读，无共享可变状态。
 */
public final class IsolationConfig {

    private final JavaPlugin plugin;

    public IsolationConfig(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public FileConfiguration cfg() {
        return plugin.getConfig();
    }

    // ---------- 基础开关 ----------
    public boolean enabled() {
        return cfg().getBoolean("settings.enabled", true);
    }

    public boolean debug() {
        return cfg().getBoolean("settings.debug-logging", false);
    }

    public long applyDelayTicks() {
        return Math.max(0L, cfg().getLong("settings.apply-delay-ticks", 1L));
    }

    /** 拥有此权限的玩家完全绕过隔离（不保存/不切换数据） */
    public String bypassPermission() {
        String s = cfg().getString("settings.bypass-permission", "worldisolation.bypass");
        return s == null || s.trim().isEmpty() ? "worldisolation.bypass" : s;
    }

    public boolean bypass(org.bukkit.entity.Player p) {
        if (p == null) return false;
        String perm = bypassPermission();
        if (!perm.isEmpty() && p.hasPermission(perm)) return true;
        for (String s : cfg().getStringList("settings.bypass-player-whitelist")) {
            if (s != null && s.equalsIgnoreCase(p.getName())) return true;
        }
        return false;
    }

    // ---------- 世界组 ----------
    /**
     * 读取 groups 段：组名 -> 该组包含的世界名集合（小写）。
     * 未显式分组的世界按 settings.unassigned-group 处理。
     */
    public Map<String, Set<String>> groups() {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        org.bukkit.configuration.ConfigurationSection section = cfg().getConfigurationSection("groups");
        if (section == null) return out;
        for (String group : section.getKeys(false)) {
            Set<String> worlds = new LinkedHashSet<>();
            for (String w : section.getStringList(group)) {
                if (w != null && !w.trim().isEmpty()) worlds.add(w.trim().toLowerCase(Locale.ROOT));
            }
            out.put(group.toLowerCase(Locale.ROOT), worlds);
        }
        return out;
    }

    /** 未显式分组的世界归入的组名（默认 default） */
    public String unassignedGroup() {
        String s = cfg().getString("settings.unassigned-group", "default");
        return s == null || s.trim().isEmpty() ? "default" : s.toLowerCase(Locale.ROOT);
    }

    /** 某世界属于哪个组（大小写不敏感），永不返回 null */
    public String groupOf(String worldName) {
        if (worldName == null) return unassignedGroup();
        String key = worldName.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, Set<String>> e : groups().entrySet()) {
            if (e.getValue().contains(key)) return e.getKey();
        }
        return unassignedGroup();
    }

    /**
     * 世界对象版本：同时匹配内部名、命名空间 key 与别名，兼容命名空间世界。
     * 优先用精确名匹配，再用 key.toString() 与别名兜底。
     */
    public String groupOf(org.bukkit.World world) {
        if (world == null) return unassignedGroup();
        String name = world.getName();
        String direct = groupOf(name);
        if (!unassignedGroup().equals(direct)) return direct;

        // 命名空间 key 兜底（如 "worlds:resource"）
        try {
            org.bukkit.NamespacedKey key = world.getKey();
            if (key != null) {
                String byKey = groupOf(key.toString());
                if (!unassignedGroup().equals(byKey)) return byKey;
                String byKeyName = groupOf(key.getKey());
                if (!unassignedGroup().equals(byKeyName)) return byKeyName;
            }
        } catch (Exception ignored) { }

        // WorldApi 别名兜底（若 WorldCore 已安装）
        try {
            IsolationPlugin pl = org.bukkit.plugin.java.JavaPlugin.getPlugin(IsolationPlugin.class);
            if (pl != null && pl.getApi() != null && name != null) {
                String canonical = pl.getApi().resolveName(name);
                if (canonical != null && !canonical.equalsIgnoreCase(name)) {
                    String byAlias = groupOf(canonical);
                    if (!unassignedGroup().equals(byAlias)) return byAlias;
                }
            }
        } catch (Exception ignored) { }
        return unassignedGroup();
    }

    /** 列出所有组名（含默认组），有序 */
    public List<String> groupNames() {
        Set<String> names = new LinkedHashSet<>(groups().keySet());
        names.add(unassignedGroup());
        List<String> out = new ArrayList<>(names);
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    public List<String> worldsOfGroup(String group) {
        Set<String> ws = groups().get(group == null ? "" : group.toLowerCase(Locale.ROOT));
        if (ws == null) return new ArrayList<>();
        List<String> out = new ArrayList<>(ws);
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    // ---------- 每个隔离数据组的开关（全局作用于所有组） ----------
    public boolean isolateInventory() {
        return cfg().getBoolean("isolation.inventory", true);
    }

    public boolean isolateEnderChest() {
        return cfg().getBoolean("isolation.ender-chest", true);
    }

    public boolean isolateExp() {
        return cfg().getBoolean("isolation.exp", true);
    }

    public boolean isolateGamemode() {
        return cfg().getBoolean("isolation.gamemode", true);
    }

    public boolean isolateHealth() {
        return cfg().getBoolean("isolation.health", true);
    }

    public boolean isolateHunger() {
        return cfg().getBoolean("isolation.hunger", true);
    }

    public boolean isolatePotionEffects() {
        return cfg().getBoolean("isolation.potion-effects", true);
    }

    // ---------- 消息 ----------
    private String prefix() {
        return ChatColor.translateAlternateColorCodes('&', msg("prefix", "&7[&b世界隔离&7] "));
    }

    public String msg(String path, String def) {
        String v = cfg().getString("messages." + path, def);
        return v == null ? def : v;
    }

    public String message(String path, String def) {
        return prefix() + ChatColor.translateAlternateColorCodes('&', msg(path, def));
    }

    /** 带 {group} 占位符的消息 */
    public String messageGroup(String path, String def, String group) {
        String v = msg(path, def).replace("{group}", group == null ? "" : group);
        return prefix() + ChatColor.translateAlternateColorCodes('&', v);
    }
}
