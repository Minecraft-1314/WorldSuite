package sh.pcx.worldcore;

import org.bukkit.ChatColor;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 统一配置读取辅助类。
 * 插件的所有开关、阈值与提示语均从 config.yml 读取，保证不存在"死配置"。
 * 消息支持 & 颜色码与 {占位符}：message(key, "{world}", name, ...)。
 */
public final class ConfigHelper {

    private final Plugin plugin;

    public ConfigHelper(Plugin plugin) {
        this.plugin = plugin;
    }

    public boolean getBoolean(String path, boolean def) {
        return plugin.getConfig().getBoolean(path, def);
    }

    public String getString(String path, String def) {
        String value = plugin.getConfig().getString(path, def);
        return value == null ? def : value;
    }

    public int getInt(String path, int def) {
        return plugin.getConfig().getInt(path, def);
    }

    public long getLong(String path, long def) {
        return plugin.getConfig().getLong(path, def);
    }

    public List<String> getStringList(String path) {
        List<String> value = plugin.getConfig().getStringList(path);
        return value == null ? new ArrayList<>() : new ArrayList<>(value);
    }

    /** 读取 settings.&lt;path&gt; 的字符串列表并翻译 & 颜色码。 */
    public List<String> settingMessageList(String path) {
        List<String> out = new ArrayList<>();
        for (String line : getStringList(path)) {
            out.add(ChatColor.translateAlternateColorCodes('&', line));
        }
        return out;
    }

    /** 读取 messages.&lt;key&gt;，按成对占位符替换并翻译 & 颜色码。 */
    public String message(String key, String... pairs) {
        String raw = plugin.getConfig().getString("messages." + key, key);
        if (raw == null) raw = key;
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            raw = raw.replace(pairs[i], pairs[i + 1]);
        }
        return ChatColor.translateAlternateColorCodes('&', raw);
    }

    /** 读取 messages.&lt;key&gt; 的字符串列表并翻译 & 颜色码。 */
    public List<String> messageList(String key) {
        return settingMessageList("messages." + key);
    }

    /** 调试日志：仅当 settings.debug-logging 为 true 时输出。 */
    public void debug(String text) {
        if (getBoolean("settings.debug-logging", false)) {
            plugin.getLogger().info("[WorldCore DEBUG] " + text);
        }
    }

    /** 世界是否允许创建/导入/加载/传送（白名单 + 黑名单）。 */
    public boolean isWorldAllowed(String name) {
        if (name == null) return false;
        for (String blocked : getStringList("settings.blocked-worlds")) {
            String b = blocked.trim();
            if (!b.isEmpty() && same(b, name)) return false;
        }
        List<String> allowed = getStringList("settings.allowed-worlds");
        if (!allowed.isEmpty()) {
            for (String a : allowed) {
                String t = a.trim();
                if (!t.isEmpty() && same(t, name)) return true;
            }
            return false;
        }
        return true;
    }

    /** 世界是否受保护（禁止卸载/删除）。主世界始终自动受保护。 */
    public boolean isProtected(String name, String mainWorldName) {
        if (name == null) return false;
        if (mainWorldName != null && same(mainWorldName, name)) return true;
        for (String p : getStringList("settings.protected-worlds")) {
            String t = p.trim();
            if (!t.isEmpty() && same(t, name)) return true;
        }
        return false;
    }

    /** 别名存储键：根据 settings.case-insensitive-lookup 决定是否小写化。 */
    public String key(String name) {
        return getBoolean("settings.case-insensitive-lookup", true)
                ? name.toLowerCase(Locale.ROOT) : name;
    }

    /** 名字比较：根据 settings.case-insensitive-lookup 决定大小写敏感。 */
    public boolean same(String a, String b) {
        if (a == null || b == null) return false;
        return getBoolean("settings.case-insensitive-lookup", true)
                ? a.equalsIgnoreCase(b) : a.equals(b);
    }

    /** 别名分隔符（settings.alias-separator）。 */
    public String aliasSeparator() {
        return getString("settings.alias-separator", "→");
    }
}
