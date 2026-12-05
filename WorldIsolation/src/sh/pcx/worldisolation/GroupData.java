package sh.pcx.worldisolation;

import org.bukkit.GameMode;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 一个隔离组的一份玩家数据快照（背包 / 末影箱 / 经验 / 游戏模式 / 生命饥饿 / 药水效果）。
 * 设计要点：
 * - 一旦构造完成即视为不可变：构造时对所有 ItemStack 深拷贝；applyTo 交给玩家前再克隆一次，
 *   确保缓存快照与玩家实体完全隔离，杜绝跨组数据串味，适配 Folia 多线程。
 * - 序列化使用 Bukkit 自带 serialize()/deserialize()，不依赖 NMS / 第三方库。
 */
public final class GroupData {

    private final ItemStack[] storage;     // 36 格主背包
    private final ItemStack[] armor;       // 4 格护甲
    private final ItemStack offhand;       // 副手
    private final ItemStack[] enderChest;  // 末影箱
    private final int expLevel;
    private final float expProgress;
    private final GameMode gameMode;
    private final double health;
    private final double maxHealth;        // 捕获时的最大生命（用于精确还原）
    private final int foodLevel;
    private final float saturation;
    private final float exhaustion;
    private final List<PotionEffect> effects;

    public GroupData(ItemStack[] storage, ItemStack[] armor, ItemStack offhand, ItemStack[] enderChest,
                     int expLevel, float expProgress, GameMode gameMode,
                     double health, int foodLevel, float saturation, float exhaustion,
                     List<PotionEffect> effects) {
        this(storage, armor, offhand, enderChest, expLevel, expProgress, gameMode,
                health, health, foodLevel, saturation, exhaustion, effects);
    }

    private GroupData(ItemStack[] storage, ItemStack[] armor, ItemStack offhand, ItemStack[] enderChest,
                      int expLevel, float expProgress, GameMode gameMode,
                      double health, double maxHealth, int foodLevel, float saturation, float exhaustion,
                      List<PotionEffect> effects) {
        this.storage = cloneItems(storage);
        this.armor = cloneItems(armor);
        this.offhand = offhand == null ? null : offhand.clone();
        this.enderChest = cloneItems(enderChest);
        this.expLevel = expLevel;
        this.expProgress = expProgress;
        this.gameMode = gameMode;
        this.health = health;
        this.maxHealth = maxHealth;
        this.foodLevel = foodLevel;
        this.saturation = saturation;
        this.exhaustion = exhaustion;
        this.effects = new ArrayList<>();
        if (effects != null) {
            for (PotionEffect e : effects) this.effects.add(e); // PotionEffect 本身不可变
        }
    }

    /** 深拷贝 ItemStack 数组（保留 null 空槽）。 */
    private static ItemStack[] cloneItems(ItemStack[] src) {
        if (src == null) return new ItemStack[0];
        ItemStack[] out = new ItemStack[src.length];
        for (int i = 0; i < src.length; i++) out[i] = src[i] == null ? null : src[i].clone();
        return out;
    }

    // ---------- 捕获 ----------
    /** 从玩家当前状态捕获一份新快照（不修改玩家）。 */
    public static GroupData capture(Player p) {
        ItemStack[] storage = p.getInventory().getContents();
        ItemStack[] armor = p.getInventory().getArmorContents();
        ItemStack offhand = p.getInventory().getItemInOffHand();
        ItemStack[] ender = p.getEnderChest().getContents();
        int level = p.getLevel();
        float exp = p.getExp();
        GameMode gm = p.getGameMode();
        double health = p.getHealth();
        double maxHealth = p.getMaxHealth();
        int food = p.getFoodLevel();
        float sat = p.getSaturation();
        float exh = p.getExhaustion();
        List<PotionEffect> effects = new ArrayList<>(p.getActivePotionEffects());
        return new GroupData(storage, armor, offhand, ender, level, exp, gm,
                health, maxHealth, food, sat, exh, effects);
    }

    /** 构造一份"全新初始"快照（用于首次进入新组且配置了 fresh-on-first-visit）。 */
    public static GroupData fresh(IsolationConfig cfg) {
        int ecSize = 27;
        GameMode gm = GameMode.SURVIVAL;
        String gmName = cfg.cfg().getString("settings.default-gamemode", "SURVIVAL");
        try { gm = GameMode.valueOf(gmName.toUpperCase(Locale.ROOT)); }
        catch (Exception ignored) { }
        return new GroupData(new ItemStack[36], new ItemStack[4], null,
                new ItemStack[ecSize], 0, 0f, gm, 20d, 20d, 20, 5f, 0f,
                new ArrayList<>());
    }

    // ---------- 应用 ----------
    /** 按配置开关把快照应用到玩家（未开启的隔离项保持玩家当前状态不变）。 */
    public void applyTo(Player p, IsolationConfig cfg) {
        if (!p.isOnline()) return;
        if (cfg.isolateInventory()) {
            p.getInventory().setContents(cloneItems(storage));
            p.getInventory().setArmorContents(cloneItems(armor));
            p.getInventory().setItemInOffHand(offhand == null ? null : offhand.clone());
        }
        if (cfg.isolateEnderChest()) {
            int size = p.getEnderChest().getSize();
            ItemStack[] target = new ItemStack[size];
            for (int i = 0; i < size; i++) {
                target[i] = i < enderChest.length && enderChest[i] != null ? enderChest[i].clone() : null;
            }
            p.getEnderChest().setContents(target);
        }
        if (cfg.isolateExp()) {
            p.setLevel(Math.max(0, expLevel));
            float safeExp = Float.isFinite(expProgress) ? Math.max(0f, Math.min(1f, expProgress)) : 0f;
            p.setExp(safeExp);
        }
        if (cfg.isolateGamemode() && gameMode != null) {
            p.setGameMode(gameMode);
        }
        if (cfg.isolateHealth()) {
            // 先还原当时的最大生命，再按当前 max 对健康值做 clamp；允许 0（死亡状态）
            double max = Math.max(1d, maxHealth);
            if (maxHealth > 0 && Double.isFinite(maxHealth)) {
                try { p.setMaxHealth(maxHealth); } catch (Exception ignored) { }
            }
            double currentMax = p.getMaxHealth();
            double safe = Double.isFinite(health) ? Math.max(0d, Math.min(health, currentMax)) : currentMax;
            try { p.setHealth(Math.max(0d, safe)); } catch (Exception ignored) { }
        }
        if (cfg.isolateHunger()) {
            p.setFoodLevel(Math.max(0, Math.min(20, foodLevel)));
            p.setSaturation(Float.isFinite(saturation) ? Math.max(0f, Math.min(20f, saturation)) : 0f);
            p.setExhaustion(Float.isFinite(exhaustion) ? Math.max(0f, Math.min(40f, exhaustion)) : 0f);
        }
        if (cfg.isolatePotionEffects()) {
            p.clearActivePotionEffects();
            for (PotionEffect e : effects) {
                try { p.addPotionEffect(e); } catch (Exception ignored) { }
            }
        }
    }

    // ---------- 序列化 ----------
    /** 把 ItemStack 数组序列化为定长列表（null 槽用空串占位）。 */
    private static List<Object> serializeItems(ItemStack[] items) {
        List<Object> out = new ArrayList<>(items.length);
        for (ItemStack it : items) {
            if (it == null || it.getType().isAir()) out.add("");
            else out.add(it.serialize());
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static ItemStack[] deserializeItems(List<?> list, int length) {
        ItemStack[] out = new ItemStack[length];
        for (int i = 0; i < length && i < list.size(); i++) {
            Object o = list.get(i);
            if (o instanceof Map) {
                try {
                    out[i] = ItemStack.deserialize((Map<String, Object>) o);
                } catch (Exception ignored) { out[i] = null; }
            }
        }
        return out;
    }

    /** 序列化为可写入 YAML 的 Map。 */
    public Map<String, Object> serialize() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("inventory", serializeItems(storage));
        out.put("armor", serializeItems(armor));
        out.put("offhand", offhand == null || offhand.getType().isAir() ? "" : offhand.serialize());
        out.put("ender-chest", serializeItems(enderChest));
        out.put("exp-level", expLevel);
        out.put("exp-progress", expProgress);
        out.put("gamemode", gameMode == null ? "SURVIVAL" : gameMode.name());
        out.put("health", health);
        out.put("max-health", maxHealth);
        out.put("food-level", foodLevel);
        out.put("saturation", saturation);
        out.put("exhaustion", exhaustion);
        List<Object> fx = new ArrayList<>();
        for (PotionEffect e : effects) fx.add(e.serialize());
        out.put("effects", fx);
        return out;
    }

    /** 从 YAML 反序列化。 */
    @SuppressWarnings("unchecked")
    public static GroupData deserialize(Map<?, ?> map) {
        ItemStack[] storage = deserializeItems(list(map.get("inventory")), 36);
        ItemStack[] armor = deserializeItems(list(map.get("armor")), 4);
        ItemStack offhand = null;
        Object oh = map.get("offhand");
        if (oh instanceof Map) {
            try { offhand = ItemStack.deserialize((Map<String, Object>) oh); }
            catch (Exception ignored) { }
        }
        ItemStack[] ender = deserializeItems(list(map.get("ender-chest")), 27);
        int level = num(map.get("exp-level")).intValue();
        float exp = num(map.get("exp-progress")).floatValue();
        GameMode gm = GameMode.SURVIVAL;
        try { gm = GameMode.valueOf(String.valueOf(map.get("gamemode")).toUpperCase(Locale.ROOT)); }
        catch (Exception ignored) { }
        double health = num(map.get("health")).doubleValue();
        double maxHealth = map.containsKey("max-health")
                ? num(map.get("max-health")).doubleValue() : Math.max(20d, health);
        int food = num(map.get("food-level")).intValue();
        float sat = num(map.get("saturation")).floatValue();
        float exh = num(map.get("exhaustion")).floatValue();
        List<PotionEffect> effects = new ArrayList<>();
        for (Object o : list(map.get("effects"))) {
            if (o instanceof Map) {
                try {
                    // 1.21 的 PotionEffect 只有 Map 构造器，没有静态 deserialize
                    effects.add(new PotionEffect((Map<String, Object>) o));
                } catch (Exception ignored) { }
            }
        }
        return new GroupData(storage, armor, offhand, ender, level, exp, gm,
                health, maxHealth, food, sat, exh, effects);
    }

    /** 从 YamlConfiguration 读取某一组（兼容旧格式） */
    public static GroupData fromSection(ConfigurationSection sec) {
        if (sec == null) return null;
        Map<String, Object> map = new LinkedHashMap<>();
        for (String k : sec.getKeys(false)) map.put(k, sec.get(k));
        return deserialize(map);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o) {
        if (o instanceof List) return (List<Object>) o;
        return new ArrayList<>();
    }

    private static Number num(Object o) {
        if (o instanceof Number) return (Number) o;
        if (o instanceof String) {
            try { return Double.parseDouble((String) o); } catch (Exception ignored) { }
        }
        return 0;
    }

    // ---------- getters（供调试 / 命令查看） ----------
    public int storageCount() {
        int n = 0;
        for (ItemStack it : storage) if (it != null && !it.getType().isAir()) n++;
        return n;
    }

    public GameMode gameMode() { return gameMode; }
    public int expLevel() { return expLevel; }
}
