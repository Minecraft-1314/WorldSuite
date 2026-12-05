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
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * 每世界规则管理器（rules.yml）—— 最全面可配置。
 * 覆盖：基础、时间天气、刷怪上限、刷怪频率、世界边界、高级、
 *       玩家状态（进服/切世界应用）、世界属性、行为限制、以及全部 gamerule。
 * 每一项通过 RuleDef 统一描述（分类/中文名/中文描述/类型/可选值/应用函数），GUI 与 apply 共用。
 */
public class RuleManager {

    private final Plugin plugin;
    private final File file;
    private final Object lock = new Object();
    // 不可变规则快照缓存：高频事件（移动/攻击/刷怪等）读取规则时零锁、零遍历。
    // 仅在 setRule/removeWorld/load/reload 时失效重建。
    private final ConcurrentHashMap<String, Map<String, Object>> ruleCache = new ConcurrentHashMap<>();
    private YamlConfiguration cfg;

    public RuleManager(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "rules.yml");
        load();
    }

    public void load() {
        synchronized (lock) {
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
        ruleCache.clear(); // 重载后所有快照失效
    }

    /** 使某世界的规则快照失效（写入后调用） */
    private void invalidate(String world) { if (world != null) ruleCache.remove(world); }
    private void invalidateAll() { ruleCache.clear(); }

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
        public final String name;          // 中文名称
        public final String desc;          // 中文描述
        public final String type;          // BOOL / INT / LONG / DOUBLE / FLOAT / ENUM / STRING
        public final String[] options;     // GUI 左键循环的可选值，null 表示用聊天输入
        public final Object defaultVal;    // writeExample 默认值，null 表示跳过
        public final BiConsumer<World, Object> setter; // 世界级应用函数；null=玩家规则或组合键
        public final boolean playerRule;   // true=进服/切世界在玩家线程应用

        RuleDef(String key, String category, String name, String desc, String type,
                String[] options, Object defaultVal, BiConsumer<World, Object> setter, boolean playerRule) {
            this.key = key; this.category = category; this.name = name; this.desc = desc;
            this.type = type; this.options = options; this.defaultVal = defaultVal;
            this.setter = setter; this.playerRule = playerRule;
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

    /** 按分类取规则定义（保持定义顺序） */
    public static List<RuleDef> defsOfCat(String cat) {
        List<RuleDef> out = new ArrayList<>();
        for (RuleDef d : DEFS.values()) if (d.category.equals(cat)) out.add(d);
        return out;
    }

    private static LinkedHashMap<String, RuleDef> buildDefs() {
        LinkedHashMap<String, RuleDef> m = new LinkedHashMap<>();
        String[] tf = {"true", "false"};

        // 分类 1：基础
        add(m, "gamemode", "基础", "游戏模式", "玩家进入该世界时的默认游戏模式（生存/创造/冒险/旁观）。",
                "ENUM", new String[]{"SURVIVAL", "CREATIVE", "ADVENTURE", "SPECTATOR"}, "SURVIVAL", null, true);
        add(m, "difficulty", "基础", "难度", "世界难度：和平/简单/普通/困难，影响怪物伤害与饥饿等。",
                "ENUM", new String[]{"PEACEFUL", "EASY", "NORMAL", "HARD"}, "NORMAL",
                (w, v) -> { try { w.setDifficulty(Difficulty.valueOf(String.valueOf(v).toUpperCase(Locale.ROOT))); } catch (Exception ignored) { } }, false);
        add(m, "pvp", "基础", "玩家对抗", "是否允许玩家之间互相攻击（PvP）。",
                "BOOL", tf, true, (w, v) -> w.setPVP(toBool(v)), false);
        add(m, "spawn-x", "基础", "出生点X", "世界出生点的 X 坐标（需与 Y、Z 一起设置才生效）。",
                "INT", null, null, null, false);
        add(m, "spawn-y", "基础", "出生点Y", "世界出生点的 Y 坐标（需与 X、Z 一起设置才生效）。",
                "INT", null, null, null, false);
        add(m, "spawn-z", "基础", "出生点Z", "世界出生点的 Z 坐标（需与 X、Y 一起设置才生效）。",
                "INT", null, null, null, false);
        add(m, "spawn-yaw", "基础", "出生朝向", "世界出生点的水平朝向角度（0~360）。",
                "FLOAT", null, null, null, false);

        // 分类 2：时间天气
        add(m, "time", "时间天气", "时间预设", "把世界时间设为预设时刻：白天/正午/夜晚/午夜/日出/日落。",
                "ENUM", new String[]{"day", "noon", "night", "midnight", "sunrise", "sunset"}, "day",
                (w, v) -> setTime(w, v), false);
        add(m, "full-time", "时间天气", "精确时间", "直接设置世界的总tick时间（1tick≈1/20秒，一天=24000tick）。",
                "LONG", null, null, (w, v) -> w.setFullTime(toLong(v)), false);
        add(m, "weather", "时间天气", "天气预设", "设置天气：晴天/下雨/雷暴。",
                "ENUM", new String[]{"clear", "rain", "thunder"}, "clear",
                (w, v) -> setWeather(w, v), false);
        add(m, "weather-duration", "时间天气", "降雨时长", "当前降雨持续的 tick 数。",
                "INT", null, null, (w, v) -> w.setWeatherDuration(toInt(v)), false);
        add(m, "thunder-duration", "时间天气", "雷暴时长", "当前雷暴持续的 tick 数。",
                "INT", null, null, (w, v) -> w.setThunderDuration(toInt(v)), false);
        add(m, "clear-weather-duration", "时间天气", "晴天时长", "距离下一次天气变化的 tick 数。",
                "INT", null, null, (w, v) -> w.setClearWeatherDuration(toInt(v)), false);

        // 分类 3：刷怪上限
        for (SpawnCategory sc : SpawnCategory.values()) {
            final SpawnCategory fsc = sc;
            String cn = sc.name().toLowerCase(Locale.ROOT);
            add(m, "limit-" + cn, "刷怪上限", cn + " 上限",
                    "设置 " + cn + " 类实体的世界同时存在数量上限（对应 /gamerule 之外的刷怪配额）。",
                    "INT", null, null, (w, v) -> w.setSpawnLimit(fsc, toInt(v)), false);
        }

        // 分类 4：刷怪频率
        for (SpawnCategory sc : SpawnCategory.values()) {
            final SpawnCategory fsc = sc;
            String cn = sc.name().toLowerCase(Locale.ROOT);
            add(m, "ticks-" + cn, "刷怪频率", cn + " 间隔",
                    "设置 " + cn + " 类实体的自然生成尝试间隔（tick），越大生成越慢。",
                    "INT", null, null, (w, v) -> w.setTicksPerSpawns(fsc, toInt(v)), false);
        }

        // 分类 5：世界边界
        add(m, "border-size", "世界边界", "边界大小", "世界边界的直径（方块），默认 29999984。",
                "DOUBLE", null, null, (w, v) -> w.getWorldBorder().setSize(toDouble(v)), false);
        add(m, "border-center-x", "世界边界", "边界中心X", "世界边界中心的 X 坐标。",
                "DOUBLE", null, null,
                (w, v) -> w.getWorldBorder().setCenter(toDouble(v), w.getWorldBorder().getCenter().getZ()), false);
        add(m, "border-center-z", "世界边界", "边界中心Z", "世界边界中心的 Z 坐标。",
                "DOUBLE", null, null,
                (w, v) -> w.getWorldBorder().setCenter(w.getWorldBorder().getCenter().getX(), toDouble(v)), false);
        add(m, "border-damage", "世界边界", "边界伤害", "玩家越界后每秒受到的伤害量。",
                "DOUBLE", null, null, (w, v) -> w.getWorldBorder().setDamageAmount(toDouble(v)), false);
        add(m, "border-buffer", "世界边界", "缓冲距离", "玩家越界后开始受伤前可进入边界外的距离。",
                "DOUBLE", null, null, (w, v) -> w.getWorldBorder().setDamageBuffer(toDouble(v)), false);
        add(m, "border-warning-distance", "世界边界", "警告距离", "玩家距边界多少格时显示红色警告边框。",
                "INT", null, null, (w, v) -> w.getWorldBorder().setWarningDistance(toInt(v)), false);
        add(m, "border-warning-time", "世界边界", "警告时间", "越界警告闪烁持续的秒数。",
                "INT", null, null, (w, v) -> w.getWorldBorder().setWarningTime(toInt(v)), false);

        // 分类 6：高级（世界属性）
        add(m, "auto-save", "高级", "自动保存", "是否允许该世界自动保存（关闭后需手动保存）。",
                "BOOL", tf, null, (w, v) -> w.setAutoSave(toBool(v)), false);
        add(m, "hardcore", "高级", "极限模式", "是否为极限模式（死亡后无法复活，难度锁定困难）。",
                "BOOL", tf, null, (w, v) -> w.setHardcore(toBool(v)), false);
        add(m, "keep-spawn-in-memory", "高级", "常驻出生区", "是否常驻加载出生点区块（关闭可降低内存占用）。",
                "BOOL", tf, null, (w, v) -> w.setKeepSpawnInMemory(toBool(v)), false);
        add(m, "allow-monster-spawning", "高级", "允许怪物生成", "是否允许敌对生物在该世界自然生成（对应 doMobSpawning 游戏规则）。",
                "BOOL", tf, null, (w, v) -> w.setGameRule(GameRule.DO_MOB_SPAWNING, toBool(v)), false);
        add(m, "spawn-flags-monsters", "高级", "生成标志-怪物", "是否允许怪物类生物自然生成（组合键，与动物标志一起应用）。",
                "BOOL", tf, null, null, false);
        add(m, "spawn-flags-animals", "高级", "生成标志-动物", "是否允许动物类生物自然生成（组合键，与怪物标志一起应用）。",
                "BOOL", tf, null, null, false);
        add(m, "void-damage-enabled", "高级", "虚空伤害", "玩家掉入虚空时是否受到伤害（由服务端内部处理，此项保留作配置参考）。",
                "BOOL", tf, null, null, false);
        add(m, "void-damage-amount", "高级", "虚空伤害量", "玩家在虚空每秒受到的伤害量（由服务端内部处理，作配置参考）。",
                "FLOAT", null, null, null, false);
        add(m, "void-damage-min-build-offset", "高级", "虚空伤害高度", "低于最低建筑高度多少格开始受到虚空伤害（由服务端内部处理，作配置参考）。",
                "DOUBLE", null, null, null, false);

        // 分类 7：世界属性（新增）
        add(m, "spawn-protection-radius", "世界属性", "出生保护半径",
                "出生点周围禁止破坏/放置的半径（格）；0 表示不启用，需要配合行为限制使用。",
                "INT", null, null, null, false);
        add(m, "can-generate-structures", "世界属性", "生成结构",
                "是否在该世界生成村庄、神殿等自然结构（关卡生成器属性，仅作配置参考，需世界生成器支持）。",
                "BOOL", tf, null, null, false);
        add(m, "ambient-spawn-limit", "世界属性", "环境生物上限",
                "环境类生物（如蝙蝠）的世界同时存在数量上限。",
                "INT", null, null, (w, v) -> w.setAmbientSpawnLimit(toInt(v)), false);
        add(m, "water-animal-spawn-limit", "世界属性", "水生动物上限",
                "水生动物类的世界同时存在数量上限。",
                "INT", null, null, (w, v) -> w.setWaterAnimalSpawnLimit(toInt(v)), false);
        add(m, "water-ambient-spawn-limit", "世界属性", "水生环境上限",
                "水生环境类生物的世界同时存在数量上限。",
                "INT", null, null, (w, v) -> w.setWaterAmbientSpawnLimit(toInt(v)), false);
        add(m, "water-underground-spawn-limit", "世界属性", "地下水生上限",
                "地下含水层中生物的世界同时存在数量上限。",
                "INT", null, null, (w, v) -> w.setWaterUndergroundCreatureSpawnLimit(toInt(v)), false);

        // 分类 8：玩家状态（进服/切世界时在玩家线程应用）
        add(m, "player-health", "玩家状态", "生命值", "玩家进入该世界时设置的生命值（1~最大生命）。",
                "DOUBLE", null, null, null, true);
        add(m, "player-food-level", "玩家状态", "饥饿等级", "玩家进入该世界时设置的饥饿等级（0~20）。",
                "INT", null, null, null, true);
        add(m, "player-saturation", "玩家状态", "饱和度", "玩家进入该世界时设置的饱和度（0~20）。",
                "FLOAT", null, null, null, true);
        add(m, "player-level", "玩家状态", "经验等级", "玩家进入该世界时设置的经验等级。",
                "INT", null, null, null, true);
        add(m, "player-exp", "玩家状态", "经验进度", "玩家进入该世界时设置的经验进度（0~1）。",
                "FLOAT", null, null, null, true);
        add(m, "player-allow-flight", "玩家状态", "允许飞行", "玩家进入该世界时是否允许飞行（需模式支持）。",
                "BOOL", tf, null, null, true);
        add(m, "player-fly-speed", "玩家状态", "飞行速度", "玩家在该世界的飞行速度（默认 0.1）。",
                "FLOAT", null, null, null, true);
        add(m, "player-walk-speed", "玩家状态", "步行速度", "玩家在该世界的步行速度（默认 0.2）。",
                "FLOAT", null, null, null, true);
        add(m, "player-clear-effects", "玩家状态", "清除药水效果",
                "玩家进入该世界时是否清除身上所有药水效果。",
                "BOOL", tf, null, null, true);
        add(m, "player-effects", "玩家状态", "给予药水效果",
                "进入该世界时给予的药水效果，格式：效果ID:时长秒:等级，多个用英文逗号分隔（如 SPEED:30:1,JUMP:60:2）。",
                "STRING", null, null, null, true);

        // 分类 9：行为限制（需配合 config.yml 的 behavior-control 开关）
        for (String k : BehaviorListener.ALL_KEYS) {
            String[] info = BehaviorListener.info(k);
            add(m, k, "行为限制", info[0], info[1] + "（需在 config.yml 开启 behavior-control.enabled）",
                    "BOOL", tf, null, null, false);
        }

        // 分类 10：全部 gamerule（动态枚举，最完整）
        for (GameRule<?> gr : GameRule.values()) {
            String k = gr.getName();
            if (m.containsKey(k)) continue;
            String type = gr.getType() == Boolean.class ? "BOOL"
                    : gr.getType() == Integer.class ? "INT" : "STRING";
            String[] opts = gr.getType() == Boolean.class ? tf : null;
            add(m, k, "游戏规则", gameRuleName(gr), gameRuleDesc(gr), type, opts, null,
                    (w, v) -> applyGameRule(w, gr, v), false);
        }
        return m;
    }

    private static void add(LinkedHashMap<String, RuleDef> m, String key, String cat,
                            String name, String desc, String type, String[] opts, Object def,
                            BiConsumer<World, Object> setter, boolean playerRule) {
        m.put(key, new RuleDef(key, cat, name, desc, type, opts, def, setter, playerRule));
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

    /** 返回该世界规则的不可变快照（高频事件零开销读取）。 */
    public Map<String, Object> getRules(String world) {
        Map<String, Object> cached = ruleCache.get(world);
        if (cached != null) return cached;
        Map<String, Object> out = new LinkedHashMap<>();
        synchronized (lock) {
            ConfigurationSection root = cfg.getConfigurationSection("worlds");
            if (root != null) {
                ConfigurationSection s = root.getConfigurationSection(world);
                if (s != null) for (String k : s.getKeys(false)) out.put(k, s.get(k));
            }
        }
        Map<String, Object> snapshot = Collections.unmodifiableMap(out);
        Map<String, Object> prev = ruleCache.putIfAbsent(world, snapshot);
        return prev != null ? prev : snapshot;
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

    /** 设置规则并按需立即应用 */
    public void setRule(String world, String key, Object value) {
        synchronized (lock) {
            ConfigurationSection s = world(world);
            if (value == null) s.set(key, null); else s.set(key, value);
            save();
        }
        invalidate(world); // 写入后快照失效，下一次读取重建
        if (plugin.getConfig().getBoolean("settings.apply-immediately-on-set", true)) {
            applyWorld(world);
            applyPlayerRuleToWorld(world, key, value);
        }
    }

    public void removeWorld(String world) {
        synchronized (lock) {
            ConfigurationSection root = cfg.getConfigurationSection("worlds");
            if (root != null) root.set(world, null);
            save();
        }
        invalidate(world);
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
    public void apply(Player player, World w) { apply(player, w, true); }

    /** 进服/切世界时应用；withGamemode=false 时跳过游戏模式 */
    public void apply(Player player, World w, boolean withGamemode) {
        final String name = w.getName();
        final Map<String, Object> rules = getRules(name);
        player.getScheduler().execute(plugin, () -> {
            if (!player.isOnline()) return;
            applyPlayerRules(player, rules, withGamemode);
        }, () -> plugin.getLogger().warning("应用玩家规则失败: " + name), 0L);
        applyWorldInternal(w);
    }

    /** 设置单条玩家规则后立即对该世界在线玩家应用 */
    private void applyPlayerRuleToWorld(String worldName, String key, Object value) {
        RuleDef def = DEFS.get(key);
        if (def == null || !def.playerRule) return;
        World w = resolveWorld(worldName);
        if (w == null) return;
        Map<String, Object> one = new LinkedHashMap<>();
        one.put(key, value);
        for (Player p : w.getPlayers()) {
            p.getScheduler().execute(plugin, () -> applyPlayerRules(p, one, true), null, 1L);
        }
    }

    /** 把所有玩家状态规则应用到玩家（每项独立 try-catch，单项失败不影响其它） */
    private void applyPlayerRules(Player p, Map<String, Object> rules, boolean withGamemode) {
        if (withGamemode) {
            Object gm = rules.get("gamemode");
            if (gm != null) {
                try { p.setGameMode(GameMode.valueOf(String.valueOf(gm).toUpperCase(Locale.ROOT))); }
                catch (IllegalArgumentException ignored) { }
            }
        }
        if (rules.containsKey("player-health")) {
            try {
                double max = Math.max(1d, p.getMaxHealth());
                double v = Math.min(Math.max(0.1d, toDouble(rules.get("player-health"))), max);
                p.setHealth(v);
            } catch (Exception ignored) { }
        }
        if (rules.containsKey("player-food-level")) {
            try { p.setFoodLevel(clamp(toInt(rules.get("player-food-level")), 0, 20)); } catch (Exception ignored) { }
        }
        if (rules.containsKey("player-saturation")) {
            try { p.setSaturation(clamp(toFloat(rules.get("player-saturation")), 0f, 20f)); } catch (Exception ignored) { }
        }
        if (rules.containsKey("player-level")) {
            try { p.setLevel(Math.max(0, toInt(rules.get("player-level")))); } catch (Exception ignored) { }
        }
        if (rules.containsKey("player-exp")) {
            try { p.setExp(clamp(toFloat(rules.get("player-exp")), 0f, 1f)); } catch (Exception ignored) { }
        }
        if (rules.containsKey("player-allow-flight")) {
            try { p.setAllowFlight(toBool(rules.get("player-allow-flight"))); } catch (Exception ignored) { }
        }
        if (rules.containsKey("player-fly-speed")) {
            try { p.setFlySpeed(clamp(toFloat(rules.get("player-fly-speed")), -1f, 1f)); } catch (Exception ignored) { }
        }
        if (rules.containsKey("player-walk-speed")) {
            try { p.setWalkSpeed(clamp(toFloat(rules.get("player-walk-speed")), -1f, 1f)); } catch (Exception ignored) { }
        }
        if (rules.containsKey("player-clear-effects") && toBool(rules.get("player-clear-effects"))) {
            try { p.clearActivePotionEffects(); } catch (Exception ignored) { }
        }
        Object fx = rules.get("player-effects");
        if (fx != null && !String.valueOf(fx).trim().isEmpty()) {
            for (String spec : String.valueOf(fx).split(",")) {
                try {
                    String[] parts = spec.trim().split(":");
                    if (parts.length < 2) continue;
                    PotionEffectType type = PotionEffectType.getByName(parts[0].toUpperCase(Locale.ROOT));
                    if (type == null) continue;
                    int seconds = clamp(toInt(parts[1]), 1, 3600);       // 1秒~1小时，杜绝溢出
                    int amp = clamp(parts.length >= 3 ? toInt(parts[2]) : 0, 0, 10);
                    p.addPotionEffect(new PotionEffect(type, seconds * 20, amp));
                } catch (Exception ignored) { }
            }
        }
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(v, hi)); }
    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(v, hi)); }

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
            if (rules.containsKey("spawn-x") && rules.containsKey("spawn-y") && rules.containsKey("spawn-z")) {
                try {
                    int x = toInt(rules.get("spawn-x")), y = toInt(rules.get("spawn-y")), z = toInt(rules.get("spawn-z"));
                    float yaw = rules.containsKey("spawn-yaw") ? toFloat(rules.get("spawn-yaw")) : 0f;
                    w.setSpawnLocation(x, y, z, yaw);
                } catch (Exception ex) { plugin.getLogger().warning("应用出生点失败: " + ex.getMessage()); }
            }
            if (rules.containsKey("spawn-flags-monsters") || rules.containsKey("spawn-flags-animals")) {
                boolean monsters = rules.containsKey("spawn-flags-monsters") ? toBool(rules.get("spawn-flags-monsters")) : true;
                boolean animals = rules.containsKey("spawn-flags-animals") ? toBool(rules.get("spawn-flags-animals")) : true;
                try { w.setSpawnFlags(monsters, animals); } catch (Exception ignored) { }
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static void applyGameRule(World w, GameRule<?> gr, Object v) {
        if (gr.getType() == Boolean.class) w.setGameRule((GameRule<Boolean>) gr, toBool(v));
        else if (gr.getType() == Integer.class) w.setGameRule((GameRule<Integer>) gr, toInt(v));
        else w.setGameRule((GameRule<Object>) gr, v); // 字符串等其它类型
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

    // ---------------- gamerule 中文名/描述 ----------------
    private static String gameRuleName(GameRule<?> g) {
        String n = GAME_RULE_NAMES.get(g.getName());
        return n == null ? g.getName() : n;
    }

    private static String gameRuleDesc(GameRule<?> g) {
        String d = GAME_RULE_DESCS.get(g.getName());
        return d == null ? "原版游戏规则：" + g.getName() : d;
    }

    private static final Map<String, String> GAME_RULE_NAMES = new HashMap<>();
    private static final Map<String, String> GAME_RULE_DESCS = new HashMap<>();
    static {
        gr("announceAdvancements", "公告进度", "玩家取得成就时是否向全服广播。");
        gr("blockExplosionDropDecay", "方块爆炸掉落衰减", "方块被爆炸破坏时是否按距离衰减掉落。");
        gr("commandBlockOutput", "命令块输出", "命令块执行时是否向管理员发送输出。");
        gr("commandModificationBlockLimit", "命令修改方块上限", "单条命令一次可修改的方块数量上限。");
        gr("disableElytraMovementCheck", "关闭鞘翅移动检测", "是否关闭鞘翅飞行的速度检测（高性能服务器可开）。");
        gr("disableRaids", "禁用袭击", "是否禁用村庄袭击事件。");
        gr("doDaylightCycle", "昼夜循环", "是否推进世界时间（关闭后时间静止）。");
        gr("doEntityDrops", "实体掉落", "实体死亡时是否掉落物品。");
        gr("doFireTick", "火焰蔓延", "火焰是否会蔓延与熄灭。");
        gr("doImmediateRespawn", "立即重生", "玩家死亡后立即重生，跳过死亡界面。");
        gr("doInsomnia", "幻翼生成", "玩家长时间未睡觉时是否生成幻翼。");
        gr("doLimitedCrafting", "限制合成", "玩家只能合成已解锁的配方。");
        gr("doMobLoot", "生物战利品", "生物死亡时是否掉落战利品。");
        gr("doMobSpawning", "生物生成", "是否允许生物自然生成。");
        gr("doPatrolSpawning", "巡逻生成", "是否允许灾厄村民巡逻队生成。");
        gr("doTileDrops", "方块掉落", "方块被破坏时是否掉落物品。");
        gr("doTraderSpawning", "交易生成", "是否允许流浪商人自然生成。");
        gr("doWardenSpawning", "监守者生成", "是否允许监守者自然生成。");
        gr("doWeatherCycle", "天气循环", "是否推进天气变化（关闭后天气静止）。");
        gr("drowningDamage", "溺水伤害", "玩家是否在水中窒息受伤。");
        gr("enderPearlsVanishOnDeath", "末影珍珠死亡消失", "玩家死亡时携带的末影珍珠是否消失。");
        gr("fallDamage", "坠落伤害", "玩家和生物是否受到坠落伤害。");
        gr("fireDamage", "火焰伤害", "实体是否被火焰灼伤。");
        gr("forgiveDeadPlayers", "宽恕死亡玩家", "死亡玩家被击杀后是否原谅攻击者（降低愤怒）。");
        gr("freezeDamage", "冰冻伤害", "玩家在细雪中是否受到冰冻伤害。");
        gr("globalSoundEvents", "全局音效", "部分音效是否向全维度广播。");
        gr("keepInventory", "保留物品栏", "玩家死亡后是否保留背包与经验。");
        gr("logAdminCommands", "记录管理员命令", "是否在日志中记录管理员执行的命令。");
        gr("maxCommandChainLength", "命令链长度", "命令块 chains 的最大长度。");
        gr("maxCommandForkCount", "命令分叉上限", "命令函数递归分叉的最大数量。");
        gr("maxEntityCramming", "实体拥挤上限", "同一格内实体过多时开始受伤的阈值；0 关闭。");
        gr("mobExplosionDropDecay", "生物爆炸掉落衰减", "生物爆炸时掉落是否按距离衰减。");
        gr("mobGriefing", "生物破坏", "生物是否能破坏/改变地形（如苦力怕炸地、末影人搬方块）。");
        gr("naturalRegeneration", "自然回血", "玩家饥饿度充足时是否自然恢复生命。");
        gr("playersNetherPortalCreativeDelay", "地狱门创造延迟", "创造模式玩家在地狱门中的延迟 tick。");
        gr("playersNetherPortalDefaultDelay", "地狱门默认延迟", "玩家在地狱门中的传送延迟 tick。");
        gr("playersSleepingPercentage", "睡觉百分比", "需要多少百分比玩家睡觉才能跳过夜晚。");
        gr("projectilesCanBreakBlocks", "投射物破坏方块", "投射物（如箭）是否能破坏方块。");
        gr("randomTickSpeed", "随机刻速度", "植物生长、冰块融化等随机刻的频率；0 关闭。");
        gr("reducedDebugInfo", "简化调试信息", "F3 调试界面是否显示精简信息。");
        gr("sendCommandFeedback", "发送命令反馈", "命令执行者是否收到命令反馈消息。");
        gr("showDeathMessages", "显示死亡消息", "玩家死亡时是否向聊天广播死亡信息。");
        gr("snowAccumulationHeight", "积雪高度", "雪层最大堆积层数。");
        gr("spectatorsGenerateChunks", "旁观者加载区块", "旁观模式玩家是否使周围区块保持加载。");
        gr("spawnChunkRadius", "出生区块半径", "玩家出生点周围强制加载的区块半径。");
        gr("spawnRadius", "出生半径", "玩家重生点搜索半径。");
        gr("tntExplosionDropDecay", "TNT爆炸掉落衰减", "TNT 爆炸时掉落是否按距离衰减。");
        gr("universalAnger", "普遍愤怒", "攻击一个神经元生物是否激怒同类。");
        gr("waterSourceConversion", "水源转化", "水桶放置/岩浆与水互动是否生效。");
    }
    private static void gr(String key, String name, String desc) {
        GAME_RULE_NAMES.put(key, name);
        GAME_RULE_DESCS.put(key, desc);
    }
}
