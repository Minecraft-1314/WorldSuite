package sh.pcx.worldrules;

import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.SpawnCategory;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.function.BiConsumer;

/**
 * 每世界规则管理器（rules.yml）—— 最全面可配置。
 * 覆盖：基础（模式/难度/PvP/出生点）、时间天气、刷怪上限、刷怪频率、
 *       世界边界、高级（自动保存/hardcore/虚空伤害/生成标志等）、以及全部 gamerule。
 * 每一项通过 RuleDef 统一描述（分类/类型/可选值/应用函数），GUI 与 apply 共用。
 * 设置后通过全局调度器立即应用到世界，玩家规则在玩家线程应用。
 */
public class RuleManager {

    private final Plugin plugin;
    private final File file;
    private final Object lock = new Object();
    private YamlConfiguration cfg;

    public RuleManager(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "rules.yml");
        load();
    }

    public void load() {
        if (!file.exists()) {
            try {
                plugin.getDataFolder().mkdirs();
                file.createNewFile();
            } catch (IOException ex) {
                plugin.getLogger().warning("创建 rules.yml 失败: " + ex.getMessage());
            }
        }
        cfg = YamlConfiguration.loadConfiguration(file);
    }

    public void save() {
        synchronized (lock) {
            try { cfg.save(file); }
            catch (IOException ex) { plugin.getLogger().warning("保存 rules.yml 失败: " + ex.getMessage()); }
        }
    }

    // ---------------- 规则定义表 ----------------
    public static class RuleDef {
        public final String key;
        public final String category;
        public final String type;          // BOOL / INT / LONG / DOUBLE / FLOAT / ENUM / STRING
        public final String[] options;     // GUI 左键循环的可选值，null 表示用聊天输入
        public final Object defaultVal;    // writeExample 默认值，null 表示跳过
        public final BiConsumer<World, Object> setter; // 世界级应用函数；null=玩家规则或组合键

        RuleDef(String key, String category, String type, String[] options, Object defaultVal,
                BiConsumer<World, Object> setter) {
            this.key = key; this.category = category; this.type = type;
            this.options = options; this.defaultVal = defaultVal; this.setter = setter;
        }
    }

    private static final LinkedHashMap<String, RuleDef> DEFS = buildDefs();

    public static Map<String, RuleDef> defs() { return DEFS; }
    public static RuleDef getDef(String key) { return DEFS.get(key); }

    public List<String> allKeys() { return new ArrayList<>(DEFS.keySet()); }

    public List<String> categories() {
        List<String> out = new ArrayList<>();
        for (RuleDef d : DEFS.values()) if (!out.contains(d.category)) out.add(d.category);
        return out;
    }

    private static LinkedHashMap<String, RuleDef> buildDefs() {
        LinkedHashMap<String, RuleDef> m = new LinkedHashMap<>();
        String[] tf = {"true", "false"};

        // 分类 1：基础
        add(m, "gamemode", "基础", "ENUM", new String[]{"SURVIVAL", "CREATIVE", "ADVENTURE", "SPECTATOR"}, "SURVIVAL", null);
        add(m, "difficulty", "基础", "ENUM", new String[]{"PEACEFUL", "EASY", "NORMAL", "HARD"}, "NORMAL",
                (w, v) -> { try { w.setDifficulty(Difficulty.valueOf(String.valueOf(v).toUpperCase(Locale.ROOT))); } catch (Exception ignored) { } });
        add(m, "pvp", "基础", "BOOL", tf, true, (w, v) -> w.setPVP(toBool(v)));
        add(m, "spawn-x", "基础", "INT", null, null, null);
        add(m, "spawn-y", "基础", "INT", null, null, null);
        add(m, "spawn-z", "基础", "INT", null, null, null);
        add(m, "spawn-yaw", "基础", "FLOAT", null, null, null);

        // 分类 2：时间天气
        add(m, "time", "时间天气", "ENUM", new String[]{"day", "noon", "night", "midnight", "sunrise", "sunset"}, "day",
                (w, v) -> setTime(w, v));
        add(m, "full-time", "时间天气", "LONG", null, null, (w, v) -> w.setFullTime(toLong(v)));
        add(m, "weather", "时间天气", "ENUM", new String[]{"clear", "rain", "thunder"}, "clear",
                (w, v) -> setWeather(w, v));
        add(m, "weather-duration", "时间天气", "INT", null, null, (w, v) -> w.setWeatherDuration(toInt(v)));
        add(m, "thunder-duration", "时间天气", "INT", null, null, (w, v) -> w.setThunderDuration(toInt(v)));
        add(m, "clear-weather-duration", "时间天气", "INT", null, null, (w, v) -> w.setClearWeatherDuration(toInt(v)));

        // 分类 3：刷怪上限
        for (SpawnCategory sc : SpawnCategory.values()) {
            final SpawnCategory fsc = sc;
            String cn = sc.name().toLowerCase(Locale.ROOT);
            add(m, "limit-" + cn, "刷怪上限", "INT", null, null, (w, v) -> w.setSpawnLimit(fsc, toInt(v)));
        }

        // 分类 4：刷怪频率（tick/间隔）
        for (SpawnCategory sc : SpawnCategory.values()) {
            final SpawnCategory fsc = sc;
            String cn = sc.name().toLowerCase(Locale.ROOT);
            add(m, "ticks-" + cn, "刷怪频率", "INT", null, null, (w, v) -> w.setTicksPerSpawns(fsc, toInt(v)));
        }

        // 分类 5：世界边界
        add(m, "border-size", "世界边界", "DOUBLE", null, null, (w, v) -> w.getWorldBorder().setSize(toDouble(v)));
        add(m, "border-center-x", "世界边界", "DOUBLE", null, null,
                (w, v) -> w.getWorldBorder().setCenter(toDouble(v), w.getWorldBorder().getCenter().getZ()));
        add(m, "border-center-z", "世界边界", "DOUBLE", null, null,
                (w, v) -> w.getWorldBorder().setCenter(w.getWorldBorder().getCenter().getX(), toDouble(v)));
        add(m, "border-damage", "世界边界", "DOUBLE", null, null, (w, v) -> w.getWorldBorder().setDamageAmount(toDouble(v)));
        add(m, "border-buffer", "世界边界", "DOUBLE", null, null, (w, v) -> w.getWorldBorder().setDamageBuffer(toDouble(v)));
        add(m, "border-warning-distance", "世界边界", "INT", null, null, (w, v) -> w.getWorldBorder().setWarningDistance(toInt(v)));
        add(m, "border-warning-time", "世界边界", "INT", null, null, (w, v) -> w.getWorldBorder().setWarningTime(toInt(v)));

        // 分类 6：高级
        add(m, "auto-save", "高级", "BOOL", tf, null, (w, v) -> w.setAutoSave(toBool(v)));
        add(m, "hardcore", "高级", "BOOL", tf, null, (w, v) -> w.setHardcore(toBool(v)));
        add(m, "keep-spawn-in-memory", "高级", "BOOL", tf, null, (w, v) -> w.setKeepSpawnInMemory(toBool(v)));
        add(m, "allow-monster-spawning", "高级", "BOOL", tf, null, (w, v) -> w.setAllowMonsterSpawning(toBool(v)));
        add(m, "spawn-flags-monsters", "高级", "BOOL", tf, null, null); // 组合键
        add(m, "spawn-flags-animals", "高级", "BOOL", tf, null, null);  // 组合键
        add(m, "void-damage-enabled", "高级", "BOOL", tf, null, (w, v) -> w.setVoidDamageEnabled(toBool(v)));
        add(m, "void-damage-amount", "高级", "FLOAT", null, null, (w, v) -> w.setVoidDamageAmount(toFloat(v)));
        add(m, "void-damage-min-build-offset", "高级", "DOUBLE", null, null,
                (w, v) -> w.setVoidDamageMinBuildHeightOffset(toDouble(v)));

        // 分类 7：全部 gamerule（动态枚举，最完整）
        for (GameRule<?> gr : GameRule.values()) {
            String k = gr.getName();
            if (m.containsKey(k)) continue; // 如 pvp 已在基础项处理
            String type = gr.getType() == Boolean.class ? "BOOL"
                    : gr.getType() == Integer.class ? "INT" : "STRING";
            String[] opts = gr.getType() == Boolean.class ? tf : null;
            add(m, k, "游戏规则", type, opts, null, (w, v) -> applyGameRule(w, gr, v));
        }
        return m;
    }

    private static void add(LinkedHashMap<String, RuleDef> m, String key, String cat, String type,
                            String[] opts, Object def, BiConsumer<World, Object> setter) {
        m.put(key, new RuleDef(key, cat, type, opts, def, setter));
    }

    // ---------------- 配置读写 ----------------
    private ConfigurationSection world(String w) {
        synchronized (lock) {
            ConfigurationSection root = cfg.getConfigurationSection("worlds");
            if (root == null) root = cfg.createSection("worlds");
            ConfigurationSection s = root.getConfigurationSection(w);
            if (s == null) s = root.createSection(w);
            return s;
        }
    }

    public Map<String, Object> getRules(String world) {
        Map<String, Object> out = new LinkedHashMap<>();
        synchronized (lock) {
            ConfigurationSection root = cfg.getConfigurationSection("worlds");
            if (root == null) return out;
            ConfigurationSection s = root.getConfigurationSection(world);
            if (s == null) return out;
            for (String k : s.getKeys(false)) out.put(k, s.get(k));
        }
        return out;
    }

    public List<String> listConfiguredWorlds() {
        List<String> out = new ArrayList<>();
        synchronized (lock) {
            ConfigurationSection root = cfg.getConfigurationSection("worlds");
            if (root != null) out.addAll(root.getKeys(false));
        }
        Collections.sort(out);
        return out;
    }

    public Object getRule(String world, String key) {
        synchronized (lock) { return world(world).get(key); }
    }

    /** 设置规则并按需立即应用（世界级走全局调度器，玩家级走玩家线程） */
    public void setRule(String world, String key, Object value) {
        synchronized (lock) {
            ConfigurationSection s = world(world);
            if (value == null) s.set(key, null); else s.set(key, value);
            save();
        }
        if (plugin.getConfig().getBoolean("settings.apply-immediately-on-set", true)) {
            applyWorld(world);
            if ("gamemode".equals(key)) applyGamemode(world, value);
        }
    }

    public void removeWorld(String world) {
        synchronized (lock) {
            ConfigurationSection root = cfg.getConfigurationSection("worlds");
            if (root != null) root.set(world, null);
            save();
        }
    }

    // ---------------- 应用逻辑 ----------------
    private World resolveWorld(String name) {
        World w = Bukkit.getWorld(name);
        if (w != null) return w;
        try { w = Bukkit.getWorld(NamespacedKey.fromString(name)); if (w != null) return w; }
        catch (Exception ignored) { }
        for (World world : Bukkit.getWorlds()) if (world.getName().equalsIgnoreCase(name)) return world;
        return null;
    }

    /** 进服/切世界时应用（含玩家规则） */
    public void apply(Player player, World w) {
        apply(player, w, true);
    }

    /** 进服/切世界时应用；withGamemode=false 时跳过游戏模式 */
    public void apply(Player player, World w, boolean withGamemode) {
        final String name = w.getName();
        final Map<String, Object> rules = getRules(name);
        player.getScheduler().execute(plugin, () -> {
            if (withGamemode) {
                Object gm = rules.get("gamemode");
                if (gm != null) {
                    try { player.setGameMode(GameMode.valueOf(String.valueOf(gm).toUpperCase(Locale.ROOT))); }
                    catch (IllegalArgumentException ignored) { }
                }
            }
        }, () -> plugin.getLogger().warning("应用玩家规则失败: " + name), 0L);
        applyWorldInternal(w);
    }

    /** 设置后立即应用某世界的世界级规则 */
    public void applyWorld(String worldName) {
        World w = resolveWorld(worldName);
        if (w != null) applyWorldInternal(w);
    }

    private void applyWorldInternal(World w) {
        final String name = w.getName();
        final Map<String, Object> rules = getRules(name);
        Bukkit.getGlobalRegionScheduler().execute(plugin, () -> {
            for (Map.Entry<String, Object> e : rules.entrySet()) {
                String key = e.getKey();
                RuleDef def = DEFS.get(key);
                if (def == null || def.setter == null) continue;
                try { def.setter.accept(w, e.getValue()); }
                catch (Exception ex) { plugin.getLogger().warning("应用规则 " + key + " 失败: " + ex.getMessage()); }
            }
            // 组合键：出生点
            if (rules.containsKey("spawn-x") && rules.containsKey("spawn-y") && rules.containsKey("spawn-z")) {
                try {
                    int x = toInt(rules.get("spawn-x")), y = toInt(rules.get("spawn-y")), z = toInt(rules.get("spawn-z"));
                    float yaw = rules.containsKey("spawn-yaw") ? toFloat(rules.get("spawn-yaw")) : 0f;
                    w.setSpawnLocation(x, y, z, yaw);
                } catch (Exception ex) { plugin.getLogger().warning("应用出生点失败: " + ex.getMessage()); }
            }
            // 组合键：生成标志
            if (rules.containsKey("spawn-flags-monsters") || rules.containsKey("spawn-flags-animals")) {
                boolean monsters = rules.containsKey("spawn-flags-monsters") ? toBool(rules.get("spawn-flags-monsters")) : true;
                boolean animals = rules.containsKey("spawn-flags-animals") ? toBool(rules.get("spawn-flags-animals")) : true;
                try { w.setSpawnFlags(monsters, animals); } catch (Exception ignored) { }
            }
        });
    }

    /** 对世界内所有在线玩家应用游戏模式 */
    private void applyGamemode(String worldName, Object value) {
        World w = resolveWorld(worldName);
        if (w == null) return;
        GameMode gm;
        try { gm = GameMode.valueOf(String.valueOf(value).toUpperCase(Locale.ROOT)); }
        catch (Exception ex) { return; }
        final GameMode fgm = gm;
        for (Player p : w.getPlayers()) {
            p.getScheduler().execute(plugin, () -> p.setGameMode(fgm), null, 1L);
        }
    }

    private static void applyGameRule(World w, GameRule<?> gr, Object v) {
        if (gr.getType() == Boolean.class) w.setGameRule((GameRule<Boolean>) gr, toBool(v));
        else if (gr.getType() == Integer.class) w.setGameRule((GameRule<Integer>) gr, toInt(v));
    }

    private static void setTime(World w, Object v) {
        if (v instanceof Number) { w.setTime(((Number) v).longValue()); return; }
        switch (String.valueOf(v).toLowerCase(Locale.ROOT)) {
            case "day": w.setTime(1000L); break;
            case "noon": w.setTime(6000L); break;
            case "night": w.setTime(13000L); break;
            case "midnight": w.setTime(18000L); break;
            case "sunrise": w.setTime(23000L); break;
            case "sunset": w.setTime(12000L); break;
            default: break;
        }
    }

    private static void setWeather(World w, Object v) {
        switch (String.valueOf(v).toLowerCase(Locale.ROOT)) {
            case "clear": w.setStorm(false); w.setThundering(false); break;
            case "rain": w.setStorm(true); w.setThundering(false); break;
            case "thunder": w.setStorm(true); w.setThundering(true); break;
            default: break;
        }
    }

    public boolean isGameRule(String key) {
        RuleDef d = DEFS.get(key);
        return d != null && "游戏规则".equals(d.category);
    }

    public static boolean boolVal(Object v) {
        if (v instanceof Boolean) return (Boolean) v;
        return Boolean.parseBoolean(String.valueOf(v));
    }

    private static boolean toBool(Object v) {
        if (v instanceof Boolean) return (Boolean) v;
        return Boolean.parseBoolean(String.valueOf(v));
    }
    private static int toInt(Object v) {
        if (v instanceof Number) return ((Number) v).intValue();
        try { return Integer.parseInt(String.valueOf(v)); } catch (Exception ex) { return 0; }
    }
    private static long toLong(Object v) {
        if (v instanceof Number) return ((Number) v).longValue();
        try { return Long.parseLong(String.valueOf(v)); } catch (Exception ex) { return 0L; }
    }
    private static double toDouble(Object v) {
        if (v instanceof Number) return ((Number) v).doubleValue();
        try { return Double.parseDouble(String.valueOf(v)); } catch (Exception ex) { return 0D; }
    }
    private static float toFloat(Object v) {
        if (v instanceof Number) return ((Number) v).floatValue();
        try { return Float.parseFloat(String.valueOf(v)); } catch (Exception ex) { return 0F; }
    }

    /** 生成一份最详细的示例配置（除游戏规则外全部键，游戏规则保持世界默认） */
    public void writeExample(String world) {
        ConfigurationSection s = world(world);
        for (RuleDef d : DEFS.values()) {
            if (d.defaultVal == null) continue;
            if (s.getKeys(false).isEmpty() || !s.contains(d.key)) s.set(d.key, d.defaultVal);
        }
        save();
    }
}
