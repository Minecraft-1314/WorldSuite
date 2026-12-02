package sh.pcx.worlddimensions;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 维度开关核心逻辑：按世界名维护"已关闭"集合。
 * - 配置即数据源：settings.disabled-worlds 保存关闭的世界，开关操作会写回配置文件。
 * - 未加载但磁盘存在的世界也可被关闭（按名字匹配）。
 * - 仅阻止进入，不传送/踢出已在目标世界内的玩家。
 * Folia：所有判定只读配置的不可变快照，无共享可变状态。
 */
public class DimensionManager {

    private final JavaPlugin plugin;

    public DimensionManager(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    private String msg(String path, String def) {
        String v = cfg().getString("messages." + path, def);
        return v == null ? def : v;
    }

    private String prefix() {
        return ChatColor.translateAlternateColorCodes('&', msg("prefix", "&7[&b世界维度&7] "));
    }

    /** 格式化一条带前缀的消息 */
    public String message(String path, String def, String world, String env) {
        String v = msg(path, def);
        v = v.replace("{world}", world == null ? "" : world)
             .replace("{env}", env == null ? "" : env);
        return prefix() + ChatColor.translateAlternateColorCodes('&', v);
    }

    /** 总开关是否启用 */
    public boolean isEnabled() {
        return cfg().getBoolean("settings.enabled", true);
    }

    /** 读取已关闭世界列表（小写，去重） */
    private Set<String> disabledSet() {
        Set<String> out = new LinkedHashSet<>();
        for (String s : cfg().getStringList("settings.disabled-worlds")) {
            if (s == null || s.isEmpty()) continue;
            out.add(s.toLowerCase(Locale.ROOT));
        }
        return out;
    }

    /** 某世界当前是否开启（允许进入）：不在关闭列表中即为开启 */
    public boolean isOpen(String worldName) {
        if (worldName == null) return true;
        return !disabledSet().contains(worldName.toLowerCase(Locale.ROOT));
    }

    /** 设置某世界开关，并写回配置文件 */
    public void setOpen(String worldName, boolean open) {
        if (worldName == null) return;
        Set<String> disabled = disabledSet();
        String key = worldName.toLowerCase(Locale.ROOT);
        if (open) disabled.remove(key);
        else disabled.add(key);
        List<String> list = new ArrayList<>(disabled);
        Collections.sort(list, String.CASE_INSENSITIVE_ORDER);
        cfg().set("settings.disabled-worlds", list);
        plugin.saveConfig();
    }

    /** 切换开关，返回切换后的状态 */
    public boolean toggle(String worldName) {
        boolean now = isOpen(worldName);
        setOpen(worldName, !now);
        return !now;
    }

    /** 玩家是否可绕过限制 */
    public boolean bypass(Player p) {
        if (p == null) return false;
        String perm = cfg().getString("settings.bypass-permission", "worlddimensions.bypass");
        if (perm != null && !perm.isEmpty() && p.hasPermission(perm)) return true;
        for (String s : cfg().getStringList("settings.player-whitelist")) {
            if (s != null && s.equalsIgnoreCase(p.getName())) return true;
        }
        return false;
    }

    /** 传送原因是否需要检查；空列表表示全部 */
    public boolean causeChecked(org.bukkit.event.player.PlayerTeleportEvent.TeleportCause cause) {
        List<String> causes = cfg().getStringList("settings.check-causes");
        if (causes.isEmpty()) return true;
        if (cause == null) return true;
        for (String s : causes) if (s.equalsIgnoreCase(cause.name())) return true;
        return false;
    }

    /** 返回目标世界名对应的已加载世界对象（大小写不敏感 + 命名空间兜底） */
    public World resolveWorld(String name) {
        if (name == null) return null;
        World w = Bukkit.getWorld(name);
        if (w != null) return w;
        try {
            w = Bukkit.getWorld(org.bukkit.NamespacedKey.fromString(name));
            if (w != null) return w;
        } catch (Exception ignored) { }
        for (World world : Bukkit.getWorlds())
            if (world.getName().equalsIgnoreCase(name)) return world;
        return null;
    }

    /** 维度中文名，用于消息/GUI */
    public String envName(World w) {
        if (w == null) return "未知";
        switch (w.getEnvironment()) {
            case NORMAL: return "主世界";
            case NETHER: return "下界";
            case THE_END: return "末地";
            case CUSTOM: return "自定义";
            default: return w.getEnvironment().name();
        }
    }

    /** 全部世界名（含可选未加载），已加载优先 */
    public List<String> listWorlds() {
        boolean showUnloaded = cfg().getBoolean("settings.show-unloaded-worlds", true);
        return WorldLister.list(plugin, showUnloaded);
    }
}
