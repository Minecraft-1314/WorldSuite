package sh.pcx.worlddimensions;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 统一世界列表工具：已加载世界（Bukkit.getWorlds，权威） + 磁盘上存在但尚未加载的世界。
 * 支持普通世界、Folia/Paper 命名空间维度（dimensions/命名空间/路径/level.dat → 命名空间:路径）
 * 以及 Worlds 插件管理的世界（plugins/Worlds/名字/level.dat）。
 * 已加载世界优先，大小写不敏感去重，不区分大小写排序。
 */
public final class WorldLister {

    private WorldLister() {}

    /** 列出所有世界名（已加载 + 可选未加载）。 */
    public static List<String> list(Plugin plugin, boolean showUnloaded) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        Set<String> loadedLower = new HashSet<>();
        for (World w : Bukkit.getWorlds()) {
            String n = w.getName();
            loadedLower.add(n.toLowerCase(Locale.ROOT));
            out.add(n);
        }
        if (showUnloaded) {
            for (String n : scanDisk(plugin)) {
                if (loadedLower.contains(n.toLowerCase(Locale.ROOT))) continue;
                out.add(n);
            }
        }
        List<String> result = new ArrayList<>(out);
        Collections.sort(result, String.CASE_INSENSITIVE_ORDER);
        return result;
    }

    /** 该世界当前是否已加载。 */
    public static boolean isLoaded(String name) {
        if (name == null) return false;
        for (World w : Bukkit.getWorlds())
            if (w.getName().equalsIgnoreCase(name)) return true;
        return false;
    }

    private static List<String> scanDisk(Plugin plugin) {
        List<String> found = new ArrayList<>();
        File worldDir = null;
        File root = null;
        if (!Bukkit.getWorlds().isEmpty()) {
            try {
                worldDir = Bukkit.getWorlds().get(0).getWorldFolder();
                if (worldDir != null) root = worldDir.getParentFile();
            } catch (Exception ignored) { }
        }
        if (root == null) root = Bukkit.getWorldContainer();
        if (root == null || !root.isDirectory()) return found;

        // 世界容器根目录下直接含 level.dat 的文件夹（普通独立世界）
        addLevelDatDirs(root, found, worldDir);

        if (worldDir != null) {
            // Folia/Paper 命名空间维度：dimensions/命名空间/路径/level.dat → 命名空间:路径
            File dims = new File(worldDir, "dimensions");
            if (dims.isDirectory()) {
                File[] nss = dims.listFiles(File::isDirectory);
                if (nss != null) for (File ns : nss) {
                    File[] paths = ns.listFiles(File::isDirectory);
                    if (paths != null) for (File p : paths) {
                        if (new File(p, "level.dat").isFile())
                            addOnce(found, ns.getName() + ":" + p.getName());
                    }
                }
            }
            // 主世界文件夹下、排除标准子目录后含 level.dat 的子文件夹
            // （兼容某些把多世界塞进主世界目录的用法）
            File[] subs = worldDir.listFiles(File::isDirectory);
            if (subs != null) for (File d : subs) {
                String dn = d.getName();
                if (dn.equals("dimensions") || dn.equals("region") || dn.equals("data")
                        || dn.equals("playerdata") || dn.equals("entities") || dn.equals("datapacks")
                        || dn.equals("world")) continue;
                if (new File(d, "level.dat").isFile()) addOnce(found, dn);
            }
        }

        // Worlds 等插件管理的世界：plugins/Worlds/名字/level.dat
        File pluginRoot = plugin != null ? plugin.getDataFolder().getParentFile() : null;
        if (pluginRoot != null) {
            File worldsDir = new File(pluginRoot, "Worlds");
            if (worldsDir.isDirectory()) addLevelDatDirs(worldsDir, found, worldDir);
        }
        return found;
    }

    private static void addLevelDatDirs(File dir, List<String> out, File skipDir) {
        File[] subs = dir.listFiles(File::isDirectory);
        if (subs == null) return;
        for (File d : subs) {
            if (skipDir != null && d.getAbsoluteFile().equals(skipDir.getAbsoluteFile())) continue;
            if (new File(d, "level.dat").isFile()) addOnce(out, d.getName());
        }
    }

    private static void addOnce(List<String> out, String name) {
        for (String s : out) if (s.equalsIgnoreCase(name)) return;
        out.add(name);
    }
}
