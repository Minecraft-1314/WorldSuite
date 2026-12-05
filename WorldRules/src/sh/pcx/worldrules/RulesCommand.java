package sh.pcx.worldrules;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** /worldrules（/wr）—— 世界选择 → 分类 → 规则项三级 GUI，可设置所有配置；含权限校验与立即应用 */
public class RulesCommand implements CommandExecutor, org.bukkit.event.Listener {

    private final RulesPlugin plugin;
    private final RuleManager rules;
    private static final String T_WORLDS = "§6§l选择世界 - 规则";
    private static final String T_CATS = "§5§l规则分类";
    private static final String T_RULES = "§3§l规则编辑";

    private final Map<UUID, String> editing = new ConcurrentHashMap<>();
    private final Map<UUID, String> viewingCat = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> page = new ConcurrentHashMap<>();
    private final Map<UUID, Map<Integer, String>> slots = new ConcurrentHashMap<>();
    private final Map<UUID, String[]> pending = new ConcurrentHashMap<>();

    private static final String PERM = "worldrules.use";
    /** 每页显示数量：读取配置 settings.gui-page-size，限 9~45 且为 9 的倍数（底部留 9 格操作栏） */
    private final int pageSize;

    public RulesCommand(RulesPlugin plugin, RuleManager rules) {
        this.plugin = plugin;
        this.rules = rules;
        int configured = plugin.getConfig().getInt("settings.gui-page-size", 36);
        if (configured < 9 || configured > 45) configured = 36;
        // 向下对齐到 9 的倍数
        configured = configured - (configured % 9);
        this.pageSize = configured;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission(PERM)) { msg(sender, "&c你没有权限使用此命令"); return true; }
        if (args.length == 0) {
            if (sender instanceof Player) openWorldsGui((Player) sender); else sendHelp(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "set":
                if (args.length < 4) { msg(sender, "&c用法: /wr set <世界> <规则键> <值>"); break; }
                rules.setRule(args[1], args[2], parseValue(args[2], join(args, 3)));
                msg(sender, "&a已设置并应用 &f" + args[1] + " &7/ &f" + args[2]);
                break;
            case "get":
                if (args.length < 3) { msg(sender, "&c用法: /wr get <世界> <规则键>"); break; }
                Object v = rules.getRule(args[1], args[2]);
                RuleManager.RuleDef gd = RuleManager.getDef(args[2]);
                if (gd != null) {
                    msg(sender, "&e" + gd.name + " &7(&f" + gd.key + "&7) &7[&f" + gd.category + "&7]");
                    msg(sender, "&7描述: &f" + gd.desc);
                }
                msg(sender, "&f" + args[1] + " &7/ &f" + args[2] + " &7= &f" + (v == null ? "&c(未设置)" : v));
                break;
            case "list":
                List<String> ws = rules.listConfiguredWorlds();
                msg(sender, "&a已配置规则的世界（&f" + ws.size() + "&a）:");
                for (String w : ws) msg(sender, "  &f" + w);
                break;
            case "keys":
                if (args.length >= 2 && isCategory(args[1])) {
                    msg(sender, "&a=== " + args[1] + " 类规则（每项含中文描述） ===");
                    for (RuleManager.RuleDef d : RuleManager.defsOfCat(args[1])) {
                        msg(sender, "  &e" + d.name + " &7(&f" + d.key + "&7)&7: " + d.desc);
                    }
                } else {
                    msg(sender, "&a=== 全部可配置项（共 &f" + rules.allKeys().size() + "&a） ===");
                    for (String c : rules.categories()) {
                        msg(sender, "  &e" + c + "&7: &f" + keysOfCat(c));
                    }
                    msg(sender, "&7使用 &f/wr keys <分类> &7查看每项中文说明");
                }
                break;
            case "apply":
                if (args.length < 2) { msg(sender, "&c用法: /wr apply <世界> 立即应用全部规则"); break; }
                rules.applyWorld(args[1]);
                msg(sender, "&a已应用 &f" + args[1] + " &a的全部世界规则");
                break;
            case "reload":
                rules.load();
                msg(sender, "&a规则已重载");
                break;
            case "example":
                if (args.length < 2) { msg(sender, "&c用法: /wr example <世界>"); break; }
                rules.writeExample(args[1]);
                msg(sender, "&a已为 &f" + args[1] + " &a生成完整示例规则");
                break;
            default:
                sendHelp(sender);
        }
        return true;
    }

    private String keysOfCat(String cat) {
        List<String> out = new ArrayList<>();
        for (RuleManager.RuleDef d : RuleManager.defs().values())
            if (d.category.equals(cat)) out.add(d.key);
        return String.join(", ", out);
    }

    private boolean isCategory(String name) {
        for (String c : rules.categories()) if (c.equalsIgnoreCase(name)) return true;
        return false;
    }

    /** 按字符数折行，用于 GUI lore 中的中文描述 */
    private List<String> wrap(String text, int width) {
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int n = 0;
        for (char ch : text.toCharArray()) {
            cur.append(ch);
            n++;
            if (n >= width) { lines.add(cur.toString()); cur.setLength(0); n = 0; }
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }

    // ---------- 世界选择 GUI ----------
    private void openWorldsGui(Player p) {
        Inventory inv = Bukkit.createInventory(null, 54, T_WORLDS);
        int i = 0;
        for (String w : WorldLister.list(plugin, true)) {
            if (i >= 45) break;
            ItemStack item = new ItemStack(Material.BOOK);
            ItemMeta m = item.getItemMeta();
            if (m != null) {
                m.setDisplayName(ChatColor.AQUA + w);
                m.setLore(Arrays.asList(ChatColor.GRAY + "已配置规则项: " + rules.getRules(w).size(),
                        ChatColor.YELLOW + "点击进入分类"));
                item.setItemMeta(m);
            }
            inv.setItem(i++, item);
        }
        p.openInventory(inv);
    }

    // ---------- 分类 GUI ----------
    private void openCatsGui(Player p, String world) {
        editing.put(p.getUniqueId(), world);
        Inventory inv = Bukkit.createInventory(null, 54, T_CATS);
        int i = 0;
        for (String cat : rules.categories()) {
            int count = 0;
            for (RuleManager.RuleDef d : RuleManager.defs().values()) if (d.category.equals(cat)) count++;
            ItemStack item = new ItemStack(Material.CHEST);
            ItemMeta m = item.getItemMeta();
            if (m != null) {
                m.setDisplayName(ChatColor.GOLD + cat);
                m.setLore(Arrays.asList(ChatColor.GRAY + "配置项: " + count,
                        ChatColor.YELLOW + "点击进入"));
                item.setItemMeta(m);
            }
            inv.setItem(i++, item);
        }
        ItemStack back = new ItemStack(Material.BARRIER);
        ItemMeta bm = back.getItemMeta();
        if (bm != null) { bm.setDisplayName(ChatColor.RED + "返回世界列表"); back.setItemMeta(bm); }
        inv.setItem(49, back);
        ItemStack info = new ItemStack(Material.PAPER);
        ItemMeta im = info.getItemMeta();
        if (im != null) { im.setDisplayName(ChatColor.GOLD + "世界: " + world); info.setItemMeta(im); }
        inv.setItem(53, info);
        p.openInventory(inv);
    }

    // ---------- 规则项 GUI ----------
    private void openRulesGui(Player p, String world, String cat, int pg) {
        editing.put(p.getUniqueId(), world);
        viewingCat.put(p.getUniqueId(), cat);
        page.put(p.getUniqueId(), pg);
        Inventory inv = Bukkit.createInventory(null, 54, T_RULES);
        Map<Integer, String> slotMap = new ConcurrentHashMap<>();

        List<String> keys = new ArrayList<>();
        for (RuleManager.RuleDef d : RuleManager.defs().values())
            if (d.category.equals(cat)) keys.add(d.key);
        // 页码上界兜底：防止配置残留导致页码越界
        int maxPage = Math.max(0, (keys.size() - 1) / pageSize);
        if (pg > maxPage) pg = maxPage;
        if (pg < 0) pg = 0;
        page.put(p.getUniqueId(), pg);
        int start = pg * pageSize;
        int idx = 0;
        for (int k = start; k < keys.size() && idx < pageSize; k++, idx++) {
            String key = keys.get(k);
            Object cur = rules.getRule(world, key);
            Material mat = cur == null ? Material.GRAY_STAINED_GLASS : Material.LIME_STAINED_GLASS;
            ItemStack item = new ItemStack(mat);
            ItemMeta m = item.getItemMeta();
            if (m != null) {
                RuleManager.RuleDef def = RuleManager.getDef(key);
                String name = def == null ? key : def.name;
                String desc = def == null ? "" : def.desc;
                m.setDisplayName(ChatColor.YELLOW + name + "  §8(" + key + ")");
                List<String> lore = new ArrayList<>();
                lore.add(ChatColor.GRAY + "当前: " + (cur == null ? "§c(未设置)" : "§f" + cur));
                if (!desc.isEmpty()) {
                    // 按宽度折行显示中文描述（约 28 字符一行）
                    for (String line : wrap(desc, 28)) lore.add(ChatColor.DARK_GRAY + "» " + ChatColor.GRAY + line);
                }
                lore.add(ChatColor.GREEN + "左键: 切换/循环");
                lore.add(ChatColor.GOLD + "Shift+左键: 聊天输入自定义值");
                m.setLore(lore);
                item.setItemMeta(m);
            }
            inv.setItem(idx, item);
            slotMap.put(idx, key);
        }
        slots.put(p.getUniqueId(), slotMap);

        ItemStack prev = new ItemStack(Material.ARROW);
        ItemMeta pm = prev.getItemMeta();
        if (pm != null) { pm.setDisplayName(ChatColor.YELLOW + "上一页"); prev.setItemMeta(pm); }
        inv.setItem(45, prev);
        ItemStack next = new ItemStack(Material.ARROW);
        ItemMeta nm = next.getItemMeta();
        if (nm != null) { nm.setDisplayName(ChatColor.YELLOW + "下一页"); next.setItemMeta(nm); }
        inv.setItem(46, next);
        ItemStack back = new ItemStack(Material.BARRIER);
        ItemMeta bm = back.getItemMeta();
        if (bm != null) { bm.setDisplayName(ChatColor.RED + "返回分类"); back.setItemMeta(bm); }
        inv.setItem(49, back);
        ItemStack info = new ItemStack(Material.PAPER);
        ItemMeta im = info.getItemMeta();
        if (im != null) {
            im.setDisplayName(ChatColor.GOLD + cat);
            im.setLore(Arrays.asList(ChatColor.GRAY + "世界: " + world,
                    ChatColor.GRAY + "第 " + (pg + 1) + " 页"));
            info.setItemMeta(im);
        }
        inv.setItem(53, info);
        p.openInventory(inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        String title = e.getView().getTitle();
        if (!title.equals(T_WORLDS) && !title.equals(T_CATS) && !title.equals(T_RULES)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        if (!p.hasPermission(PERM)) { p.closeInventory(); msg(p, "&c你没有权限操作"); return; }
        int raw = e.getRawSlot();
        ItemStack cur = e.getCurrentItem();
        String dn = cur != null && cur.getItemMeta() != null && cur.getItemMeta().getDisplayName() != null
                ? ChatColor.stripColor(cur.getItemMeta().getDisplayName()) : "";

        if (title.equals(T_WORLDS)) {
            if (dn.isEmpty()) return;
            p.closeInventory(); openCatsGui(p, dn); return;
        }
        if (title.equals(T_CATS)) {
            if (raw == 49) { p.closeInventory(); openWorldsGui(p); return; }
            if (dn.isEmpty()) return;
            p.closeInventory(); openRulesGui(p, editing.get(p.getUniqueId()), dn, 0); return;
        }

        // 规则项 GUI
        String world = editing.get(p.getUniqueId());
        String cat = viewingCat.get(p.getUniqueId());
        int pg = page.getOrDefault(p.getUniqueId(), 0);
        int totalKeys = 0;
        for (RuleManager.RuleDef d : RuleManager.defs().values()) if (d.category.equals(cat)) totalKeys++;
        int maxPage = Math.max(0, (totalKeys - 1) / pageSize);
        if (raw == 45) { openRulesGui(p, world, cat, Math.max(0, pg - 1)); return; }
        if (raw == 46) { openRulesGui(p, world, cat, Math.min(maxPage, pg + 1)); return; }
        if (raw == 49) { p.closeInventory(); openCatsGui(p, world); return; }
        String key = slots.get(p.getUniqueId()) == null ? null : slots.get(p.getUniqueId()).get(raw);
        if (key == null) return;
        if (e.getClick() == ClickType.SHIFT_LEFT || e.getClick() == ClickType.SHIFT_RIGHT) {
            pending.put(p.getUniqueId(), new String[]{world, key});
            p.closeInventory();
            RuleManager.RuleDef d = RuleManager.getDef(key);
            String label = d == null ? key : d.name + "(" + key + ")";
            msg(p, "&a请在聊天输入 &f" + label + " &a的新值（cancel 取消）:");
        } else {
            Object newVal = cycleValue(key, rules.getRule(world, key));
            rules.setRule(world, key, newVal);
            openRulesGui(p, world, cat, pg);
        }
    }

    // ---------- 聊天输入 ----------
    @EventHandler(priority = EventPriority.MONITOR)
    public void onAsyncChat(AsyncChatEvent e) {
        String[] t = pending.get(e.getPlayer().getUniqueId());
        if (t == null) return;
        String text = LegacyComponentSerializer.legacySection().serialize(e.message()).trim();
        e.setCancelled(true);
        pending.remove(e.getPlayer().getUniqueId());
        handleInput(e.getPlayer(), t[0], t[1], text);
    }

    private void handleInput(Player p, String world, String key, String text) {
        if (text.equalsIgnoreCase("cancel")) { msg(p, "&7已取消"); return; }
        // setRule 会同步写盘并触发应用，必须在区域线程执行（Folia 合规）
        p.getScheduler().execute(plugin, () -> {
            rules.setRule(world, key, parseValue(key, text));
            msg(p, "&a已设置并应用 &f" + world + " &7/ &f" + key + " &7= &f" + text);
            openRulesGui(p, world, viewingCat.getOrDefault(p.getUniqueId(), "基础"),
                    page.getOrDefault(p.getUniqueId(), 0));
        }, () -> msg(p, "&c设置失败，请重试"), 0L);
    }

    private Object cycleValue(String key, Object cur) {
        RuleManager.RuleDef def = RuleManager.getDef(key);
        String[] opts = def != null ? def.options : null;
        if (opts != null && opts.length > 0) {
            int curIdx = -1;
            String cs = cur == null ? "" : String.valueOf(cur);
            for (int i = 0; i < opts.length; i++) if (opts[i].equalsIgnoreCase(cs)) { curIdx = i; break; }
            return opts[(curIdx + 1) % opts.length];
        }
        // 无常用值：布尔取反，否则清空（改用聊天输入）
        if (def != null && "BOOL".equals(def.type)) return !RuleManager.boolVal(cur);
        return cur;
    }

    private Object parseValue(String key, String val) {
        RuleManager.RuleDef def = RuleManager.getDef(key);
        if (def == null) return parseFallback(val);
        switch (def.type) {
            case "BOOL": return Boolean.parseBoolean(val);
            case "INT":
                try { return Integer.parseInt(val); } catch (Exception ex) { return val; }
            case "LONG":
                try { return Long.parseLong(val); } catch (Exception ex) { return val; }
            case "FLOAT":
                try { return Float.parseFloat(val); } catch (Exception ex) { return val; }
            case "DOUBLE":
                try { return Double.parseDouble(val); } catch (Exception ex) { return val; }
            default: return val;
        }
    }

    private Object parseFallback(String val) {
        if (val.equalsIgnoreCase("true") || val.equalsIgnoreCase("false")) return Boolean.parseBoolean(val);
        try { return Long.parseLong(val); } catch (NumberFormatException ignored) { }
        return val;
    }

    private String join(String[] args, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < args.length; i++) { if (i > from) sb.append(' '); sb.append(args[i]); }
        return sb.toString();
    }

    private void sendHelp(CommandSender s) {
        msg(s, "&a=== 世界规则（WorldRules）· 最全面可配置 ===");
        msg(s, "&f/wr &7- 打开规则 GUI（世界→分类→配置项）");
        msg(s, "&f/wr set <世界> <规则键> <值> &7- 设置并立即应用");
        msg(s, "&f/wr get <世界> <规则键> &7- 查询规则");
        msg(s, "&f/wr keys &7- 列出全部可配置项（含中文名）");
        msg(s, "&f/wr keys <分类> &7- 查看某分类每项中文说明");
        msg(s, "&f/wr apply <世界> &7- 立即应用全部规则");
        msg(s, "&f/wr list &7- 列出已配置规则的世界");
        msg(s, "&f/wr example <世界> &7- 生成完整示例规则");
        msg(s, "&f/wr reload &7- 重载规则");
    }

    private void msg(CommandSender s, String text) {
        s.sendMessage(ChatColor.translateAlternateColorCodes('&', text));
    }
}
