package sh.pcx.worlddatapacks;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.stream.Stream;

/**
 * 每世界数据包管理器（全部行为由 config.yml 驱动）。
 *
 * <ul>
 *   <li>库路径：general.library-path（相对服务器根目录，也支持绝对路径）</li>
 *   <li>库不存在时按 general.auto-create-library 决定是否自动创建</li>
 *   <li>启用时若目标已存在：general.backup-before-overwrite=true 则先备份；
 *       false 则视为「已启用」不覆盖</li>
 *   <li>形式过滤：formats.allow-zip / formats.allow-folder</li>
 *   <li>每世界上限：general.max-packs-per-world（0 为不限）</li>
 *   <li>跳过世界 / 受保护包 / 隐藏包：general.skip-worlds、packs.*</li>
 *   <li>世界文件夹解析：world-folder-resolver.namespace-colon-to-underscore</li>
 * </ul>
 *
 * 文件操作在主线程（或由调用方在全局区域调度后）同步完成；插件不主动重载世界，
 * 只通过消息提示（由命令层经 GlobalRegionScheduler 发送）。
 */
public class DatapackManager {

    /** 启用操作结果，供命令层选择对应消息。 */
    public enum EnableResult {
        OK, ALREADY, NOT_FOUND, FORMAT_NOT_ALLOWED, WORLD_SKIPPED, LIMIT_REACHED, IO_ERROR
    }

    /** 禁用操作结果，供命令层选择对应消息。 */
    public enum DisableResult {
        OK, NOT_FOUND, PROTECTED, WORLD_SKIPPED, IO_ERROR
    }

    private final Plugin plugin;
    private final FileConfiguration config;
    private final File library;

    public DatapackManager(Plugin plugin, FileConfiguration config) {
        this.plugin = plugin;
        this.config = config;
        this.library = resolveLibrary(config.getString("general.library-path", "datapacks-library"));
        if (autoCreateLibrary() && !library.exists()) {
            if (!library.mkdirs()) {
                plugin.getLogger().warning("无法创建数据包库目录: " + library.getPath());
            }
        }
    }

    /** 兼容旧签名：使用插件默认配置构造。 */
    public DatapackManager(Plugin plugin) {
        this(plugin, plugin instanceof org.bukkit.plugin.java.JavaPlugin
                ? ((org.bukkit.plugin.java.JavaPlugin) plugin).getConfig() : null);
    }

    private static File resolveLibrary(String path) {
        if (path == null || path.isBlank()) path = "datapacks-library";
        File f = new File(path);
        return f.isAbsolute() ? f : new File(Bukkit.getWorldContainer(), path);
    }

    public FileConfiguration getConfig() { return config; }

    public File getLibrary() { return library; }

    // ---------- 配置读取（每次读取，改配置重载后即生效） ----------

    private boolean bool(String key, boolean def) {
        if (config == null) return def;
        return config.getBoolean(key, def);
    }

    private int integer(String key, int def) {
        if (config == null) return def;
        return config.getInt(key, def);
    }

    private String string(String key, String def) {
        if (config == null) return def;
        String v = config.getString(key, def);
        return v == null ? def : v;
    }

    private Set<String> lowerSet(String key) {
        Set<String> out = new HashSet<>();
        if (config == null) return out;
        for (String s : config.getStringList(key)) {
            if (s != null && !s.isBlank()) out.add(s.toLowerCase(Locale.ROOT));
        }
        return out;
    }

    private boolean autoCreateLibrary() { return bool("general.auto-create-library", true); }

    private boolean backupBeforeOverwrite() { return bool("general.backup-before-overwrite", true); }

    private String backupSuffix() {
        String s = string("general.backup-suffix", ".backup");
        return s.isBlank() ? ".backup" : s;
    }

    private boolean allowZip() { return bool("formats.allow-zip", true); }

    private boolean allowFolder() { return bool("formats.allow-folder", true); }

    public boolean isWorldSkipped(String world) {
        return world != null && lowerSet("general.skip-worlds").contains(world.toLowerCase(Locale.ROOT));
    }

    public boolean isProtected(String pack) {
        return pack != null && lowerSet("packs.protected-packs").contains(pack.toLowerCase(Locale.ROOT));
    }

    private boolean isHidden(String name) {
        return name != null && lowerSet("packs.hidden-packs").contains(name.toLowerCase(Locale.ROOT));
    }

    /** 世界文件夹：优先使用已加载世界对象；否则按配置决定是否把冒号转成下划线。 */
    public File worldFolder(String name) {
        World w = Bukkit.getWorld(name);
        if (w != null) return w.getWorldFolder();
        File container = Bukkit.getWorldContainer();
        if (bool("world-folder-resolver.namespace-colon-to-underscore", true)) {
            File f = new File(container, name.replace(':', '_'));
            if (!f.isDirectory()) f = new File(container, name);
            return f;
        }
        return new File(container, name);
    }

    private File datapacksDir(String world) {
        return new File(worldFolder(world), "datapacks");
    }

    /** 是否允许该文件作为数据包（形式过滤 + 隐藏包过滤）。 */
    private boolean allowed(File f) {
        String n = f.getName();
        if (n.startsWith(".") || isHidden(n)) return false;
        if (f.isDirectory()) return allowFolder();
        if (f.isFile() && n.toLowerCase(Locale.ROOT).endsWith(".zip")) return allowZip();
        return false;
    }

    /** 库里可用的数据包（按配置过滤文件夹 / .zip / 隐藏包）。 */
    public List<String> listLibrary() {
        List<String> out = new ArrayList<>();
        File[] files = library.listFiles();
        if (files == null) return out;
        for (File f : files) {
            if (allowed(f)) out.add(f.getName());
        }
        Collections.sort(out);
        return out;
    }

    /** 某世界已启用的数据包（同样按形式与隐藏包过滤）。 */
    public List<String> listPacks(String world) {
        List<String> out = new ArrayList<>();
        File dir = datapacksDir(world);
        if (!dir.isDirectory()) return out;
        File[] files = dir.listFiles();
        if (files == null) return out;
        for (File f : files) {
            if (allowed(f)) out.add(f.getName());
        }
        Collections.sort(out);
        return out;
    }

    // ---------- 启用 / 禁用 ----------

    /** 启用数据包；保留旧 boolean 签名以便其它插件调用。 */
    public boolean enable(String world, String pack) {
        return enableDetailed(world, pack) == EnableResult.OK;
    }

    public EnableResult enableDetailed(String world, String pack) {
        if (isWorldSkipped(world)) return EnableResult.WORLD_SKIPPED;
        if (pack == null || pack.isBlank()) return EnableResult.NOT_FOUND;
        File src = new File(library, pack);
        if (!src.exists() || isHidden(pack)) return EnableResult.NOT_FOUND;
        if (!allowed(src)) return EnableResult.FORMAT_NOT_ALLOWED;

        File dir = datapacksDir(world);
        File dst = new File(dir, pack);
        int limit = integer("general.max-packs-per-world", 32);
        if (limit > 0 && listPacks(world).size() >= limit) return EnableResult.LIMIT_REACHED;

        if (dst.exists()) {
            // 目标已存在：备份开启则备份后覆盖；关闭则视为已启用，不改动。
            if (!backupBeforeOverwrite()) return EnableResult.ALREADY;
            if (!backup(dst, dir)) return EnableResult.IO_ERROR;
        } else if (!dir.exists() && !dir.mkdirs()) {
            return EnableResult.IO_ERROR;
        }

        try {
            if (src.isDirectory()) copyRecursively(src.toPath(), dst.toPath());
            else Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return EnableResult.OK;
        } catch (IOException ex) {
            plugin.getLogger().warning("启用数据包失败 " + world + "/" + pack + ": " + ex.getMessage());
            return EnableResult.IO_ERROR;
        }
    }

    /** 禁用数据包；保留旧 boolean 签名以便其它插件调用。 */
    public boolean disable(String world, String pack) {
        return disableDetailed(world, pack) == DisableResult.OK;
    }

    public DisableResult disableDetailed(String world, String pack) {
        if (isWorldSkipped(world)) return DisableResult.WORLD_SKIPPED;
        if (pack == null || pack.isBlank()) return DisableResult.NOT_FOUND;
        if (isProtected(pack)) return DisableResult.PROTECTED;
        if (isHidden(pack)) return DisableResult.NOT_FOUND;
        File target = new File(datapacksDir(world), pack);
        if (!target.exists()) return DisableResult.NOT_FOUND;
        try {
            if (target.isDirectory()) deleteRecursively(target.toPath());
            else Files.deleteIfExists(target.toPath());
            return DisableResult.OK;
        } catch (IOException ex) {
            plugin.getLogger().warning("禁用数据包失败 " + world + "/" + pack + ": " + ex.getMessage());
            return DisableResult.IO_ERROR;
        }
    }

    /** 把已存在的数据包改名为「原名 + 后缀 + 时间戳」。 */
    private boolean backup(File dst, File dir) {
        String name = dst.getName() + backupSuffix()
                + "-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS").format(new Date());
        File backup = new File(dir, name);
        int n = 1;
        while (backup.exists()) backup = new File(dir, name + "-" + (n++));
        try {
            Files.move(dst.toPath(), backup.toPath());
            return true;
        } catch (IOException ex) {
            plugin.getLogger().warning("备份数据包失败 " + dst.getPath() + ": " + ex.getMessage());
            return false;
        }
    }

    private void copyRecursively(Path src, Path dst) throws IOException {
        Files.createDirectories(dst);
        try (Stream<Path> s = Files.walk(src)) {
            for (Path p : s.toList()) {
                Path rel = src.relativize(p);
                Path target = dst.resolve(rel.toString());
                if (Files.isDirectory(p)) Files.createDirectories(target);
                else Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private void deleteRecursively(Path path) throws IOException {
        try (Stream<Path> s = Files.walk(path)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }
}
