package sh.pcx.worldpacks;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** /worldpacks（/wp）资源包命令 + GUI，全部中文可配，仅 HTTP/HTTPS */
public class PacksCommand implements CommandExecutor, Listener {

    private final PacksPlugin plugin;
    private final PackManager packs;

    /** 玩家 -> 编辑中的世界 */
    private final Map<UUID, String> editing = new ConcurrentHashMap<>();
    /** 玩家 -> 等待输入 (世界, 序号) */
    private final Map<UUID, String[]> pending = new ConcurrentHashMap<>();
    /** 玩家 -> 等待添加世界名 */
    private final Set<UUID> pendingWorld = ConcurrentHashMap.newKeySet();
    /** 玩家 -> 等待输入默认包 */
    private final Set<UUID> pendingDefault = ConcurrentHashMap.newKeySet();

    public PacksCommand(PacksPlugin plugin, PackManager packs) {
        this.plugin = plugin;
        this.packs = packs;
    }

    // ---------------- config.yml 文本与 GUI 参数读取 ----------------

    /** 读取 messages.<key>，& 颜色代码转 § */
    private String tr(String key, String def) {
        String v = plugin.getConfig().getString("messages." + key, def);
        return ChatColor.translateAlternateColorCodes('&', v == null ? def : v);
    }

    /** 占位符替换：{world} {index} {url} {hash} {count} */
    private String fmt(String text, String... pairs) {
        String out = text;
        for (int i = 0; i + 1 < pairs.length; i += 2)
            out = out.replace("{" + pairs[i] + "}", String.valueOf(pairs[i + 1]));
        return out;
    }

    private void msg(CommandSender s, String key, String def, String... pairs) {
        s.sendMessage(fmt(tr(key, def), pairs));
    }

    /** GUI 行数：9 的倍数且 9-54，非法回退 54 */
    private int rows() {
        int r = plugin.getConfig().getInt("gui-rows", 54);
        if (r < 9 || r > 54 || r % 9 != 0) return 54;
        return r;
    }

    private String titleMain() {
        return ChatColor.translateAlternateColorCodes('&',
                plugin.getConfig().getString("gui-title-main", "&6&l世界资源包"));
    }

    private String titleEdit() {
        return ChatColor.translateAlternateColorCodes('&',
                plugin.getConfig().getString("gui-title-edit", "&b&l资源包编辑"));
    }

    private Material mat(String key, Material def) {
        Material m = Material.matchMaterial(plugin.getConfig().getString("materials." + key, def.name()));
        return m == null ? def : m;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player) openMain((Player) sender); else sendHelp(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "set":
                if (args.length < 4) { msg(sender, "usage-set", "&c用法：/wp set <世界> <序号> <URL> [hash] [提示]"); break; }
                String hash = args.length > 4 ? args[4] : "";
                String prompt = args.length > 5 ? join(args, 5) : "";
                int idx;
                try { idx = Integer.parseInt(args[2]); }
                catch (NumberFormatException ex) { msg(sender, "invalid-index", "&c序号必须是数字"); break; }
                if (packs.setPack(args[1], idx, args[3], hash, prompt))
                    msg(sender, "set-ok", "&a已设置资源包");
                else
                    msg(sender, "set-fail", "&c设置失败：URL/hash 不合法或已达每世界包数上限");
                break;
            case "remove":
                if (args.length < 3) { msg(sender, "usage-remove", "&c用法：/wp remove <世界> <序号>"); break; }
                try {
                    int i = Integer.parseInt(args[2]);
                    packs.removePack(args[1], i);
                    msg(sender, "removed", "&a已移除资源包 #{index}", "index", String.valueOf(i));
                } catch (NumberFormatException ex) { msg(sender, "invalid-index", "&c序号必须是数字"); }
                break;
            case "default":
                if (args.length < 2) { msg(sender, "usage-default", "&c用法：/wp default <URL> [hash] [提示]"); break; }
                String dh = args.length > 2 ? args[2] : "";
                String dp = args.length > 3 ? join(args, 3) : "";
                if (packs.setDefaultPack(args[1], dh, dp))
                    msg(sender, "default-set", "&a已设置默认资源包");
                else
                    msg(sender, "default-fail", "&c设置失败：URL 必须为 http(s):// 开头且符合白名单、不在黑名单中");
                break;
            case "list":
                List<String> ws = packs.listConfiguredWorlds();
                msg(sender, "list-header", "&a已配置资源包的世界（&f{count}&a）：", "count", String.valueOf(ws.size()));
                for (String w : ws) {
                    msg(sender, "list-world", "&f{world}：", "world", w);
                    for (Map<String, String> p : packs.getPacks(w))
                        msg(sender, "list-pack", "  &7#&f{index} &7- &f{url}",
                                "index", p.get("index"), "url", p.get("url"));
                }
                if (!packs.getDefaultPack().isEmpty())
                    msg(sender, "list-default", "&a默认包：&f{url}", "url", packs.getDefaultPack().get("url"));
                break;
            case "apply":
                if (!(sender instanceof Player)) { msg(sender, "only-player", "&c仅玩家可用"); break; }
                if (args.length < 2) { msg(sender, "usage-apply", "&c用法：/wp apply <世界>"); break; }
                packs.apply((Player) sender, args[1]);
                msg(sender, "applied", "&a已下发资源包：{world}", "world", args[1]);
                break;
            case "reload":
                plugin.reloadConfig();
                packs.load();
                msg(sender, "reload-ok", "&a资源包配置已重载");
                break;
            default:
                sendHelp(sender);
        }
        return true;
    }

    // ---------- GUI ----------
    private void openMain(Player p) {
        int r = rows();
        int max = r - 10;                 // 可放世界项的格子数（末行前一格为止）
        int addSlot = r - 9;              // 添加按钮：最后一行第 1 格
        int defSlot = r - 8;              // 默认包按钮：最后一行第 2 格
        Inventory inv = Bukkit.createInventory(null, r, titleMain());
        int i = 0;
        for (String w : WorldLister.list(plugin, true)) {
            if (i >= max) break;
            ItemStack item = new ItemStack(mat("world-item", Material.CHEST));
            ItemMeta m = item.getItemMeta();
            if (m != null) {
                m.setDisplayName(fmt(tr("gui-name-world", "&b{world}"), "world", w));
                m.setLore(Arrays.asList(
                        fmt(tr("gui-lore-count", "&7资源包数：{count}"), "count", String.valueOf(packs.getPacks(w).size())),
                        tr("gui-lore-click", "&e点击编辑")));
                item.setItemMeta(m);
            }
            inv.setItem(i++, item);
        }
        ItemStack add = new ItemStack(mat("add", Material.EMERALD));
        ItemMeta am = add.getItemMeta();
        if (am != null) { am.setDisplayName(tr("gui-name-add-world", "&a添加世界资源包")); add.setItemMeta(am); }
        inv.setItem(addSlot, add);
        ItemStack defItem = new ItemStack(mat("default-pack", Material.GOLDEN_APPLE));
        ItemMeta dm = defItem.getItemMeta();
        if (dm != null) {
            dm.setDisplayName(tr("gui-name-default", "&6设置默认资源包"));
            String du = packs.getDefaultPack().get("url");
            dm.setLore(Collections.singletonList(fmt(tr("gui-lore-url", "&7{url}"),
                    "url", du == null ? tr("gui-lore-none", "未设置") : du)));
            defItem.setItemMeta(dm);
        }
        inv.setItem(defSlot, defItem);
        p.openInventory(inv);
    }

    private void openEdit(Player p, String world) {
        editing.put(p.getUniqueId(), world);
        int r = rows();
        int max = r - 10;
        int addSlot = r - 9;
        int backSlot = r - 5;             // 返回按钮
        int infoSlot = r - 1;             // 信息按钮
        Inventory inv = Bukkit.createInventory(null, r, titleEdit());
        List<Map<String, String>> list = packs.getPacks(world);
        int i = 0;
        for (Map<String, String> pk : list) {
            if (i >= max) break;
            ItemStack item = new ItemStack(mat("delete", Material.MAP));
            ItemMeta m = item.getItemMeta();
            if (m != null) {
                m.setDisplayName(fmt(tr("gui-name-pack", "&e#{index}"), "index", pk.get("index")));
                String h = pk.get("hash");
                m.setLore(Arrays.asList(
                        fmt(tr("gui-lore-url", "&7{url}"), "url", pk.get("url")),
                        fmt(tr("gui-lore-hash", "&7hash：{hash}"),
                                "hash", h == null || h.isEmpty() ? tr("gui-no-hash", "无") : h),
                        tr("gui-lore-right-delete", "&c右键删除")));
                item.setItemMeta(m);
            }
            inv.setItem(i++, item);
        }
        ItemStack add = new ItemStack(mat("add", Material.EMERALD));
        ItemMeta am = add.getItemMeta();
        if (am != null) { am.setDisplayName(tr("gui-name-add-pack", "&a添加资源包")); add.setItemMeta(am); }
        inv.setItem(addSlot, add);
        ItemStack back = new ItemStack(mat("back", Material.BARRIER));
        ItemMeta bm = back.getItemMeta();
        if (bm != null) { bm.setDisplayName(tr("gui-name-back", "&c返回")); back.setItemMeta(bm); }
        inv.setItem(backSlot, back);
        ItemStack info = new ItemStack(mat("info", Material.PAPER));
        ItemMeta im = info.getItemMeta();
        if (im != null) { im.setDisplayName(fmt(tr("gui-name-info", "&6世界：{world}"), "world", world)); info.setItemMeta(im); }
        inv.setItem(infoSlot, info);
        p.openInventory(inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        String title = e.getView().getTitle();
        boolean main = titleMain().equals(title);
        boolean edit = titleEdit().equals(title);
        if (!main && !edit) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        int raw = e.getRawSlot();
        int r = rows();
        ItemStack cur = e.getCurrentItem();
        String dn = cur != null && cur.getItemMeta() != null && cur.getItemMeta().getDisplayName() != null
                ? ChatColor.stripColor(cur.getItemMeta().getDisplayName()) : "";

        if (main) {
            if (raw == r - 9) {
                pendingWorld.add(p.getUniqueId()); p.closeInventory();
                msg(p, "input-world", "&a请在聊天输入世界名（输入 cancel 取消）："); return;
            }
            if (raw == r - 8) {
                pendingDefault.add(p.getUniqueId()); p.closeInventory();
                msg(p, "input-default-url", "&a请在聊天输入默认资源包 URL（可跟空格 hash 空格提示，cancel 取消）："); return;
            }
            if (dn.isEmpty()) return;
            p.closeInventory(); openEdit(p, dn); return;
        }

        // 编辑 GUI
        if (raw == r - 5) { p.closeInventory(); openMain(p); return; }
        if (raw == r - 9) {
            pending.put(p.getUniqueId(), new String[]{editing.get(p.getUniqueId()), "next"});
            p.closeInventory();
            msg(p, "input-url", "&a请在聊天输入资源包 URL（可跟空格 hash 空格提示，cancel 取消）：");
            return;
        }
        if (dn.startsWith("#") && e.getClick().isRightClick()) {
            String world = editing.get(p.getUniqueId());
            try {
                int idx = Integer.parseInt(dn.substring(1));
                packs.removePack(world, idx);
                msg(p, "gui-deleted", "&a已删除 #{index}", "index", String.valueOf(idx));
            } catch (NumberFormatException ignored) { }
            openEdit(p, world); return;
        }
    }

    // ---------- 聊天输入（Paper 优先，Bukkit 兜底） ----------
    @EventHandler(priority = EventPriority.MONITOR)
    public void onAsyncChat(AsyncChatEvent e) {
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        if (consume(e.getPlayer(), text)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLegacyChat(AsyncPlayerChatEvent e) {
        if (consume(e.getPlayer(), e.getMessage().trim())) e.setCancelled(true);
    }

    private boolean consume(Player p, String text) {
        UUID u = p.getUniqueId();
        if (pendingWorld.remove(u)) {
            if (text.equalsIgnoreCase("cancel")) return true;
            p.getScheduler().execute(plugin, () -> openEdit(p, text), null, 1L);
            return true;
        }
        if (pendingDefault.remove(u)) {
            if (text.equalsIgnoreCase("cancel")) return true;
            String[] parts = text.split("\\s+", 3);
            if (packs.setDefaultPack(parts[0], parts.length > 1 ? parts[1] : "", parts.length > 2 ? parts[2] : ""))
                msg(p, "default-set", "&a已设置默认资源包");
            else
                msg(p, "default-fail", "&c设置失败：URL 必须为 http(s):// 开头且符合白名单、不在黑名单中");
            p.getScheduler().execute(plugin, () -> openMain(p), null, 1L);
            return true;
        }
        String[] t = pending.get(u);
        if (t == null) return false;
        pending.remove(u);
        if (text.equalsIgnoreCase("cancel")) return true;
        String[] parts = text.split("\\s+", 3);
        String url = parts[0], hash = parts.length > 1 ? parts[1] : "", prompt = parts.length > 2 ? parts[2] : "";
        int idx = (t[1].equals("next")) ? nextIndex(t[0]) : parseIntSafe(t[1], 1);
        if (packs.setPack(t[0], idx, url, hash, prompt))
            msg(p, "gui-add-ok", "&a已添加资源包 #{index}", "index", String.valueOf(idx));
        else
            msg(p, "gui-add-fail", "&c添加失败：URL/hash 不合法或已达每世界包数上限");
        p.getScheduler().execute(plugin, () -> openEdit(p, t[0]), null, 1L);
        return true;
    }

    private int nextIndex(String world) {
        List<Map<String, String>> l = packs.getPacks(world);
        int max = 0;
        for (Map<String, String> m : l) max = Math.max(max, parseIntSafe(m.get("index"), 0));
        return max + 1;
    }

    private int parseIntSafe(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception ex) { return def; }
    }

    private String join(String[] args, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < args.length; i++) { if (i > from) sb.append(' '); sb.append(args[i]); }
        return sb.toString();
    }

    private void sendHelp(CommandSender s) {
        msg(s, "help-header", "&a=== 世界资源包（WorldPacks，仅 HTTP/HTTPS） ===");
        msg(s, "help-open", "&f/wp &7- 打开资源包 GUI");
        msg(s, "help-set", "&f/wp set <世界> <序号> <URL> [hash] [提示]");
        msg(s, "help-remove", "&f/wp remove <世界> <序号>");
        msg(s, "help-default", "&f/wp default <URL> [hash] [提示] &7- 默认包");
        msg(s, "help-list", "&f/wp list &7- 列出资源包");
        msg(s, "help-apply", "&f/wp apply <世界> &7- 给当前玩家下发");
        msg(s, "help-reload", "&f/wp reload &7- 重载配置");
    }
}
