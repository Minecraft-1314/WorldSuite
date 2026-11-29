package sh.pcx.worlddatapacks;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * /worlddatapacks（/wdp）命令 + GUI。
 * 所有标题、材质、消息、Lore 均读自 config.yml；中文化文本可在配置中随意改写。
 * 操作成功后若 general.reload-world-after-change=true，经 GlobalRegionScheduler
 * 给发送者推送 reload-hint（仅提示，不真正重载世界；Folia 安全）。
 */
public class DataPacksCommand implements CommandExecutor, Listener {

    private final DataPacksPlugin plugin;
    private final DatapackManager manager;
    private final FileConfiguration cfg;

    private final Map<UUID, String> editing = new ConcurrentHashMap<>();

    public DataPacksCommand(DataPacksPlugin plugin, DatapackManager manager) {
        this.plugin = plugin;
        this.manager = manager;
        this.cfg = plugin.getConfig();
    }

    // ---------- 配置读取助手 ----------

    private String m(String key, String def) {
        String v = cfg.getString("messages." + key, def);
        return v == null ? def : v;
    }

    private String g(String key, String def) {
        String v = cfg.getString("gui." + key, def);
        return v == null ? def : v;
    }

    private String mat(String key, String def) {
        return g("materials." + key, def);
    }

    /** 把 {world}/{pack}/{count}/{path}/{max} 占位符替换为实际值，并翻译 & 颜色码。 */
    private String fmt(String template, String world, String pack, int count, String path, int max) {
        String s = template
                .replace("{world}", world == null ? "" : world)
                .replace("{pack}", pack == null ? "" : pack)
                .replace("{count}", String.valueOf(count))
                .replace("{path}", path == null ? "" : path)
                .replace("{max}", String.valueOf(max));
        return ChatColor.translateAlternateColorCodes('&', s);
    }

    private String msgText(String key, String def, String world, String pack) {
        int count = manager.listPacks(world == null ? "" : world).size();
        return fmt(m(key, def), world, pack, count, manager.getLibrary().getPath(),
                cfg.getInt("general.max-packs-per-world", 32));
    }

    private void msg(CommandSender s, String text) {
        s.sendMessage(text);
    }

    /** 启用/禁用成功后发送重载提示（Folia：经全局区域调度，主线程安全）。 */
    private void scheduleReloadHint(CommandSender sender, String world) {
        if (!cfg.getBoolean("general.reload-world-after-change", true)) return;
        String hint = msgText("reload-hint", "&e数据包改动需重载世界: /wc unload &f{world}&e nosave 然后 /wc create &f{world}", world, null);
        Bukkit.getGlobalRegionScheduler().execute(plugin, () -> sender.sendMessage(hint));
    }

    // ---------- 命令 ----------

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player) openMain((Player) sender); else sendHelp(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "list": {
                if (args.length < 2) { msg(sender, fmt(m("usage-list", "&c用法: /wdp list <世界>"), null, null, 0, null, 0)); break; }
                String world = args[1];
                if (manager.isWorldSkipped(world)) {
                    msg(sender, msgText("skipped-world", "&c世界 &f{world} &c在跳过列表中，不可操作", world, null));
                    break;
                }
                List<String> enabled = manager.listPacks(world);
                msg(sender, msgText("list-header", "&a世界 &f{world} &a已启用数据包（&f{count}&a）:", world, null));
                if (enabled.isEmpty()) msg(sender, fmt(m("list-empty", "  &7(无)"), null, null, 0, null, 0));
                for (String p : enabled) msg(sender, fmt(m("list-item", "  &f{pack}"), null, p, 0, null, 0));
                break;
            }
            case "lib": {
                List<String> lib = manager.listLibrary();
                msg(sender, msgText("lib-header", "&a数据包库（&f{count}&a，位于 &f{path}&a）:", null, null));
                if (lib.isEmpty()) msg(sender, fmt(m("lib-empty", "  &7(空，请把数据包文件夹或 .zip 放入该目录)"), null, null, 0, null, 0));
                for (String p : lib) msg(sender, fmt(m("lib-item", "  &f{pack}"), null, p, 0, null, 0));
                break;
            }
            case "enable": {
                if (args.length < 3) { msg(sender, fmt(m("usage-enable", "&c用法: /wdp enable <世界> <数据包名>"), null, null, 0, null, 0)); break; }
                handleEnable(sender, args[1], args[2]);
                break;
            }
            case "disable": {
                if (args.length < 3) { msg(sender, fmt(m("usage-disable", "&c用法: /wdp disable <世界> <数据包名>"), null, null, 0, null, 0)); break; }
                handleDisable(sender, args[1], args[2]);
                break;
            }
            case "reloadhint": {
                msg(sender, msgText("reload-hint", "&e数据包改动需重载世界: /wc unload &f{world}&e nosave 然后 /wc create &f{world}",
                        sender instanceof Player ? ((Player) sender).getWorld().getName() : "", null));
                break;
            }
            default:
                sendHelp(sender);
        }
        return true;
    }

    private void handleEnable(CommandSender sender, String world, String pack) {
        DatapackManager.EnableResult r = manager.enableDetailed(world, pack);
        switch (r) {
            case OK:
                msg(sender, msgText("enabled", "&a已启用数据包 &f{pack}&a（需重载世界生效）", world, pack));
                scheduleReloadHint(sender, world);
                break;
            case ALREADY:
                msg(sender, msgText("already-enabled", "&e数据包 &f{pack} &e已在该世界启用", world, pack));
                break;
            case NOT_FOUND:
                msg(sender, msgText("notfound", "&c失败: 数据包 &f{pack} &c不存在", world, pack));
                break;
            case FORMAT_NOT_ALLOWED:
                msg(sender, msgText("notfound", "&c失败: 数据包 &f{pack} &c不存在", world, pack));
                break;
            case WORLD_SKIPPED:
                msg(sender, msgText("skipped-world", "&c世界 &f{world} &c在跳过列表中，不可操作", world, pack));
                break;
            case LIMIT_REACHED:
                msg(sender, msgText("limit-reached", "&c失败: 世界 &f{world} &c的数据包已达上限 &f{max}", world, pack));
                break;
            default:
                msg(sender, msgText("operation-failed", "&c操作失败: &f{pack}", world, pack));
        }
    }

    private void handleDisable(CommandSender sender, String world, String pack) {
        DatapackManager.DisableResult r = manager.disableDetailed(world, pack);
        switch (r) {
            case OK:
                msg(sender, msgText("disabled", "&a已禁用数据包 &f{pack}&a（需重载世界生效）", world, pack));
                scheduleReloadHint(sender, world);
                break;
            case NOT_FOUND:
                msg(sender, msgText("not-enabled", "&c失败: 世界 &f{world} &c未启用 &f{pack}", world, pack));
                break;
            case PROTECTED:
                msg(sender, msgText("protected", "&c数据包 &f{pack} &c受保护，禁止禁用", world, pack));
                break;
            case WORLD_SKIPPED:
                msg(sender, msgText("skipped-world", "&c世界 &f{world} &c在跳过列表中，不可操作", world, pack));
                break;
            default:
                msg(sender, msgText("operation-failed", "&c操作失败: &f{pack}", world, pack));
        }
    }

    // ---------- GUI ----------

    /** 取材质，配置写错则回退到默认值。 */
    private Material material(String key, String def) {
        Material m = Material.matchMaterial(mat(key, def));
        return m == null ? Material.matchMaterial(def) : m;
    }

    /** GUI 行数：1~6，非法值回退 6。 */
    private int rows() {
        int r = cfg.getInt("gui.gui-rows", 6);
        return (r >= 1 && r <= 6) ? r : 6;
    }

    private void openMain(Player p) {
        int size = rows() * 9;
        int bottom = size - 9 + 4;
        int slots = size - 9;
        Inventory inv = Bukkit.createInventory(null, size,
                fmt(g("gui-title-list", "&5&l世界数据包"), null, null, 0, null, 0));
        int i = 0;
        for (String w : Bukkit.getWorlds().stream().map(World::getName).sorted().toList()) {
            if (i >= slots) break;
            if (manager.isWorldSkipped(w)) continue;
            ItemStack item = new ItemStack(material("world-icon", "CHEST"));
            ItemMeta m = item.getItemMeta();
            if (m != null) {
                m.setDisplayName(fmt(g("world-name", "&b{world}"), w, null, 0, null, 0));
                m.setLore(Arrays.asList(
                        fmt(g("world-lore-enabled", "&7已启用数据包: &f{count}"), w, null, manager.listPacks(w).size(), null, 0),
                        fmt(g("world-lore-click", "&e点击管理"), null, null, 0, null, 0)));
                item.setItemMeta(m);
            }
            inv.setItem(i++, item);
        }
        ItemStack lib = new ItemStack(material("library-item", "BOOKSHELF"));
        ItemMeta lm = lib.getItemMeta();
        if (lm != null) {
            lm.setDisplayName(fmt(g("lib-name", "&6数据包库"), null, null, 0, null, 0));
            lm.setLore(Collections.singletonList(fmt(g("lib-lore", "&7{path}"), null, null, 0, manager.getLibrary().getPath(), 0)));
            lib.setItemMeta(lm);
        }
        inv.setItem(bottom, lib);
        p.openInventory(inv);
    }

    private void openWorld(Player p, String world) {
        editing.put(p.getUniqueId(), world);
        int size = rows() * 9;
        int bottom = size - 9 + 4;
        int slots = size - 9;
        Inventory inv = Bukkit.createInventory(null, size,
                fmt(g("gui-title-lib", "&3&l{world} - 数据包"), world, null, 0, null, 0));
        List<String> lib = manager.listLibrary();
        List<String> enabled = manager.listPacks(world);
        int i = 0;
        for (String pack : lib) {
            if (i >= slots) break;
            boolean on = enabled.contains(pack);
            boolean prot = on && manager.isProtected(pack);
            ItemStack item = new ItemStack(material(on ? "enabled" : "disabled", on ? "LIME_WOOL" : "RED_WOOL"));
            ItemMeta m = item.getItemMeta();
            if (m != null) {
                m.setDisplayName(fmt(g("pack-name", "&e{pack}"), null, pack, 0, null, 0));
                String loreKey = prot ? "pack-lore-protected" : (on ? "pack-lore-on" : "pack-lore-off");
                String loreDef = prot ? "&c受保护，无法禁用"
                        : (on ? "&a已启用（左键禁用）" : "&c未启用（左键启用）");
                m.setLore(Collections.singletonList(fmt(g(loreKey, loreDef), null, pack, 0, null, 0)));
                item.setItemMeta(m);
            }
            inv.setItem(i++, item);
        }
        ItemStack back = new ItemStack(material("back", "BARRIER"));
        ItemMeta bm = back.getItemMeta();
        if (bm != null) bm.setDisplayName(fmt(g("back-name", "&c返回"), null, null, 0, null, 0));
        inv.setItem(bottom, back);

        // 提示按钮：接 materials.hint / messages.gui-hint-name / messages.gui-hint-lore。
        ItemStack hint = new ItemStack(material("hint", "PAPER"));
        ItemMeta hm = hint.getItemMeta();
        if (hm != null) {
            hm.setDisplayName(fmt(m("gui-hint-name", "&e提示"), null, null, 0, null, 0));
            hm.setLore(Collections.singletonList(fmt(m("gui-hint-lore", "&7点击查看数据包库路径"), null, null, 0, null, 0)));
            hint.setItemMeta(hm);
        }
        inv.setItem(bottom + 1, hint);
        p.openInventory(inv);
    }

    /** 返回按钮 / 数据包库按钮所在的槽位（随 gui-rows 变化）。 */
    private int bottomSlot() { return rows() * 9 - 9 + 4; }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        String listTitle = fmt(g("gui-title-list", "&5&l世界数据包"), null, null, 0, null, 0);
        String libTitlePrefix = g("gui-title-lib", "&3&l{world} - 数据包").replace("{world}", "");
        String title = e.getView().getTitle();
        if (!listTitle.equals(title) && !title.startsWith(libTitlePrefix)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        int raw = e.getRawSlot();
        ItemStack cur = e.getCurrentItem();
        String dn = cur != null && cur.getItemMeta() != null && cur.getItemMeta().getDisplayName() != null
                ? ChatColor.stripColor(cur.getItemMeta().getDisplayName()) : "";

        if (listTitle.equals(title)) {
            if (raw == bottomSlot()) {
                msg(p, msgText("lib-path", "&e数据包库路径: &f{path}", null, null));
                return;
            }
            if (dn.isEmpty()) return;
            p.closeInventory(); openWorld(p, dn); return;
        }
        if (raw == bottomSlot()) { p.closeInventory(); openMain(p); return; }
        if (raw == bottomSlot() + 1) {
            msg(p, msgText("lib-path", "&e数据包库路径: &f{path}", null, null));
            return;
        }
        if (dn.isEmpty()) return;
        String world = editing.get(p.getUniqueId());
        if (world == null) return;
        boolean on = manager.listPacks(world).contains(dn);
        if (on) handleDisable(p, world, dn); else handleEnable(p, world, dn);
        openWorld(p, world);
    }

    private void sendHelp(CommandSender s) {
        int max = cfg.getInt("general.max-packs-per-world", 32);
        String path = manager.getLibrary().getPath();
        for (String key : new String[]{"help-header", "help-open", "help-list", "help-lib",
                "help-enable", "help-disable", "help-reload", "help-note"}) {
            String def = switch (key) {
                case "help-header" -> "&a=== 世界数据包（WorldDataPacks） ===";
                case "help-open" -> "&f/wdp &7- 打开数据包 GUI";
                case "help-list" -> "&f/wdp list <世界> &7- 列出世界已启用数据包";
                case "help-lib" -> "&f/wdp lib &7- 列出数据包库";
                case "help-enable" -> "&f/wdp enable <世界> <数据包> &7- 启用";
                case "help-disable" -> "&f/wdp disable <世界> <数据包> &7- 禁用";
                case "help-reload" -> "&f/wdp reloadhint &7- 查看重载世界方法";
                default -> "&e注意: 数据包改动需 /wc unload + /wc create 重载世界生效";
            };
            msg(s, fmt(m(key, def), null, null, 0, path, max));
        }
    }
}
