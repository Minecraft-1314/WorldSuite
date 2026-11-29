package sh.pcx.worldpacks;

import net.kyori.adventure.text.Component;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 每世界资源包管理器（packs.yml）—— 仅支持外部 HTTP/HTTPS 链接。
 * 所有校验参数（哈希要求、包数上限、URL 白名单/黑名单、下发提示、延迟等）均来自 config.yml。
 * 结构：
 *   default-pack:
 *     url: "https://..."
 *     hash: ""            # 40 位 SHA1，可留空（hash-required 为 true 时不可留空）
 *     prompt: "加载资源包？"
 *   worlds:
 *     <世界名>:
 *       1:
 *           url: "https://..."
 *           hash: ""
 *           prompt: "..."
 * 同一世界可叠加多个包（编号 1..N，上限 max-packs-per-world）。
 */
public class PackManager {

    private final Plugin plugin;
    private final File file;
    private final Object lock = new Object();
    /**
     * 玩家 -> 当前已叠加下发的资源包标识(url|hash)，用于去重与差量增删。
     * Folia 多 region 线程并发，必须用线程安全集合。
     */
    private final Map<UUID, Set<String>> applied = new ConcurrentHashMap<>();
    /**
     * 玩家 -> 当前叠加在客户端的包 UUID（由 url|hash 派生），切世界/退出时据此精确 removeResourcePack。
     * 与 applied 同步增删。
     */
    private final Map<UUID, Set<UUID>> appliedPacks = new ConcurrentHashMap<>();
    private YamlConfiguration cfg;

    /** 由 PacksPlugin 传入的 config.yml 引用 */
    private final Configuration config;

    public PackManager(Plugin plugin, Configuration config) {
        this.plugin = plugin;
        this.config = config;
        this.file = new File(plugin.getDataFolder(), "packs.yml");
        load();
    }

    // ---------------- config.yml 键读取（每键真实生效） ----------------

    private boolean cfgBool(String path, boolean def) {
        if (config == null) return def;
        return config.getBoolean(path, def);
    }

    private int cfgInt(String path, int def) {
        if (config == null) return def;
        return config.getInt(path, def);
    }

    private String cfgStr(String path, String def) {
        if (config == null) return def;
        String v = config.getString(path, def);
        return v == null ? def : v;
    }

    private List<String> cfgList(String path) {
        if (config == null) return Collections.emptyList();
        return config.getStringList(path);
    }

    /** 是否强制要求 hash（config: hash-required） */
    public boolean isHashRequired() { return cfgBool("hash-required", false); }

    /** 每世界包数上限（config: max-packs-per-world，限制 1-9999） */
    public int getMaxPacksPerWorld() {
        int v = cfgInt("max-packs-per-world", 8);
        return (v < 1 || v > 9999) ? 8 : v;
    }

    /** 进服下发延迟 tick（config: apply-delay-ticks，>=0） */
    public long getApplyDelayTicks() {
        long v = cfgInt("apply-delay-ticks", 1);
        return Math.max(0L, v);
    }

    /** 全局提示文本（config: prompt-message，空表示使用包自身的 prompt） */
    public String getPromptMessage() { return cfgStr("prompt-message", ""); }

    /** URL 白名单规则（config: url-whitelist） */
    public List<String> getUrlWhitelist() { return cfgList("url-whitelist"); }

    /** URL 黑名单规则（config: blocked-urls） */
    public List<String> getBlockedUrls() { return cfgList("blocked-urls"); }

    public void load() {
        if (!file.exists()) {
            try { plugin.getDataFolder().mkdirs(); file.createNewFile(); }
            catch (IOException ex) { plugin.getLogger().warning("创建 packs.yml 失败: " + ex.getMessage()); }
        }
        cfg = YamlConfiguration.loadConfiguration(file);
        synchronized (lock) { applied.clear(); }
    }

    public void save() {
        synchronized (lock) {
            try { cfg.save(file); }
            catch (IOException ex) { plugin.getLogger().warning("保存 packs.yml 失败: " + ex.getMessage()); }
        }
    }

    /**
     * 校验 URL：必须是 http(s) 协议；白名单非空时须命中至少一条；黑名单命中任意一条则拒绝。
     * 白名单/黑名单条目按“正则匹配”处理（不区分大小写），兼容纯域名/前缀写法。
     */
    public boolean isValidUrl(String url) {
        if (url == null) return false;
        String u = url.trim();
        String lower = u.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false;

        List<String> blocked = getBlockedUrls();
        for (String rule : blocked) {
            if (rule == null || rule.trim().isEmpty()) continue;
            if (matchesRule(lower, rule)) return false;
        }

        List<String> white = getUrlWhitelist();
        if (!white.isEmpty()) {
            boolean ok = false;
            for (String rule : white) {
                if (rule == null || rule.trim().isEmpty()) continue;
                if (matchesRule(lower, rule)) { ok = true; break; }
            }
            if (!ok) return false;
        }
        return true;
    }

    /** 规则匹配：先尝试正则（不区分大小写）；非法正则时退化为大小写不敏感子串包含 */
    private boolean matchesRule(String lowerUrl, String rule) {
        String r = rule.trim();
        try {
            return java.util.regex.Pattern.compile(r, java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(lowerUrl).find();
        } catch (java.util.regex.PatternSyntaxException ex) {
            return lowerUrl.contains(r.toLowerCase(Locale.ROOT));
        }
    }

    /** 校验 hash：hash-required=false 时空串合法；否则必须是 40 位十六进制 */
    public boolean isValidHash(String hash) {
        if (hash == null || hash.isEmpty()) return !isHashRequired();
        if (hash.length() != 40) return false;
        return hash.matches("[0-9a-fA-F]{40}");
    }

    /** 取某世界的全部资源包（按编号升序） */
    public List<Map<String, String>> getPacks(String world) {
        List<Map<String, String>> out = new ArrayList<>();
        synchronized (lock) {
            ConfigurationSection root = cfg.getConfigurationSection("worlds");
            if (root == null) return out;
            ConfigurationSection s = root.getConfigurationSection(world);
            if (s == null) return out;
            List<Integer> keys = new ArrayList<>();
            for (String k : s.getKeys(false)) {
                try { keys.add(Integer.parseInt(k)); } catch (NumberFormatException ignored) { }
            }
            Collections.sort(keys);
            for (int k : keys) {
                ConfigurationSection p = s.getConfigurationSection(String.valueOf(k));
                if (p == null) continue;
                String url = p.getString("url", "");
                if (!isValidUrl(url)) continue;
                Map<String, String> m = new LinkedHashMap<>();
                m.put("url", url);
                m.put("hash", p.getString("hash", ""));
                m.put("prompt", p.getString("prompt", ""));
                m.put("index", String.valueOf(k));
                out.add(m);
            }
        }
        return out;
    }

    /** 覆盖设置某世界的第 index 个资源包（含 URL/hash 校验与包数上限） */
    public boolean setPack(String world, int index, String url, String hash, String prompt) {
        if (!isValidUrl(url) || !isValidHash(hash)) return false;
        synchronized (lock) {
            ConfigurationSection root = cfg.getConfigurationSection("worlds");
            if (root == null) root = cfg.createSection("worlds");
            ConfigurationSection s = root.getConfigurationSection(world);
            int count = (s == null) ? 0 : s.getKeys(false).size();
            // 新增包（原位置不存在）时检查每世界包数上限
            if (s == null || s.getConfigurationSection(String.valueOf(index)) == null) {
                if (count >= getMaxPacksPerWorld()) return false;
                if (s == null) s = root.createSection(world);
            }
            ConfigurationSection p = s.createSection(String.valueOf(index));
            p.set("url", url.trim());
            p.set("hash", hash == null ? "" : hash.trim());
            p.set("prompt", prompt == null ? "" : prompt);
            save();
            // 配置变化时清空所有玩家的去重与叠加记录，使下次进服/切世界重新下发
            applied.clear();
            appliedPacks.clear();
        }
        return true;
    }

    /** 移除某世界第 index 个资源包 */
    public void removePack(String world, int index) {
        synchronized (lock) {
            ConfigurationSection root = cfg.getConfigurationSection("worlds");
            if (root == null) return;
            ConfigurationSection s = root.getConfigurationSection(world);
            if (s == null) return;
            s.set(String.valueOf(index), null);
            save();
            applied.clear();
            appliedPacks.clear();
        }
    }

    /** 设置默认资源包（含 URL/hash 校验） */
    public boolean setDefaultPack(String url, String hash, String prompt) {
        if (!isValidUrl(url) || !isValidHash(hash)) return false;
        synchronized (lock) {
            ConfigurationSection d = cfg.getConfigurationSection("default-pack");
            if (d == null) d = cfg.createSection("default-pack");
            d.set("url", url.trim());
            d.set("hash", hash == null ? "" : hash.trim());
            d.set("prompt", prompt == null ? "" : prompt);
            save();
            applied.clear();
            appliedPacks.clear();
        }
        return true;
    }

    public Map<String, String> getDefaultPack() {
        Map<String, String> m = new LinkedHashMap<>();
        synchronized (lock) {
            ConfigurationSection d = cfg.getConfigurationSection("default-pack");
            if (d == null || !isValidUrl(d.getString("url", ""))) return m;
            m.put("url", d.getString("url", ""));
            m.put("hash", d.getString("hash", ""));
            m.put("prompt", d.getString("prompt", ""));
        }
        return m;
    }

    public List<String> listConfiguredWorlds() {
        List<String> out = new ArrayList<>();
        synchronized (lock) {
            ConfigurationSection root = cfg.getConfigurationSection("worlds");
            if (root != null) {
                for (String w : root.getKeys(false)) if (!getPacks(w).isEmpty()) out.add(w);
            }
        }
        Collections.sort(out);
        return out;
    }

    /**
     * 给玩家叠加应用某世界资源包（玩家线程）。
     * 使用 Paper 的 addResourcePack(UUID,...) 多包 API：每个包由稳定 UUID 标识，多个包同时生效、互不覆盖。
     * 切换世界时先移除本插件之前添加的包，再逐个叠加新世界的包（含默认包）。
     * force=true 时忽略去重记录强制重发；延迟由 config 的 apply-delay-ticks 决定。
     */
    public void apply(Player player, String world, boolean force) {
        List<Map<String, String>> packs = new ArrayList<>(getPacks(world));
        Map<String, String> def = getDefaultPack();
        if (!def.isEmpty()) packs.add(def);
        if (packs.isEmpty()) return;
        final String wid = world;
        player.getScheduler().execute(plugin, () -> {
            try {
                UUID owner = player.getUniqueId();
                // 先移除本插件之前叠加的包，避免切世界后旧包残留；随后全量重新叠加。
                // 由于每次都先移除再加，不能用 done 去重跳过（否则切回旧世界时包不会恢复）。
                Set<UUID> previous = appliedPacks.remove(owner);
                if (previous != null) for (UUID id : previous) player.removeResourcePack(id);
                Set<UUID> active = ConcurrentHashMap.newKeySet();
                String globalPrompt = getPromptMessage();
                for (Map<String, String> p : packs) {
                    String url = p.get("url");
                    String hash = p.get("hash");
                    String id = url + "|" + hash;
                    UUID packId = UUID.nameUUIDFromBytes(id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    byte[] hashBytes = parseHash(hash);
                    String own = p.get("prompt");
                    String promptText = (globalPrompt != null && !globalPrompt.isEmpty()) ? globalPrompt : own;
                    if (promptText != null && !promptText.isEmpty()) {
                        player.addResourcePack(packId, url, hashBytes, promptText, force);
                    } else {
                        player.addResourcePack(packId, url, hashBytes, "", force);
                    }
                    active.add(packId);
                }
                appliedPacks.put(owner, active);
                applied.put(owner, ConcurrentHashMap.newKeySet());
            } catch (Throwable t) {
                // 任何异常就地记录，避免冒到 Folia 实体调度器打印无异常类型的无头堆栈
                plugin.getLogger().log(java.util.logging.Level.WARNING,
                        "下发资源包失败: " + wid + " -> " + player.getName(), t);
            }
        }, () -> plugin.getLogger().warning("下发资源包失败: " + wid + " -> " + player.getName()),
                getApplyDelayTicks());
    }

    /**
     * 把 40 位十六进制 SHA1 转成 20 字节。
     * Paper 的 addResourcePack 要求 hash 为 null 或恰好 20 字节，
     * 传空数组会抛 IllegalArgumentException("Resource pack hash should be 20 bytes long")。
     * 因此空/非法 hash 一律返回 null（客户端不做校验），避免 Folia 实体任务异常。
     */
    private byte[] parseHash(String hash) {
        if (hash == null || hash.length() != 40) return null;
        try {
            byte[] out = new byte[20];
            for (int i = 0; i < 20; i++)
                out[i] = (byte) Integer.parseInt(hash.substring(i * 2, i * 2 + 2), 16);
            return out;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** 兼容旧调用：非强制下发 */
    public void apply(Player player, String world) { apply(player, world, false); }

    /** 重连时清除去重与叠加记录（config: reapply-on-reconnect） */
    public void onReconnect(Player player) {
        applied.remove(player.getUniqueId());
        appliedPacks.remove(player.getUniqueId());
    }

    /** 退出时移除已叠加的包并按需清除去重记录 */
    public void onQuit(Player player) {
        UUID owner = player.getUniqueId();
        Set<UUID> active = appliedPacks.remove(owner);
        if (active != null) for (UUID id : active) player.removeResourcePack(id);
        if (cfgBool("clear-applied-on-quit", true)) applied.remove(owner);
    }
}
