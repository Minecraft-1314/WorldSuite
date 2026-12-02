package sh.pcx.worlddimensions;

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
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** /worlddimensions（/wdim）—— 命令 + 可视化开关 GUI */
public class DimensionsCommand implements CommandExecutor, org.bukkit.event.Listener {

    private final DimensionsPlugin plugin;
    private final DimensionManager manager;
    private static final String PERM = "worlddimensions.use";

    public DimensionsCommand(DimensionsPlugin plugin, DimensionManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission(PERM)) {
            sender.sendMessage(manager.message("no-permission", "&c你没有权限使用此命令", null, null));
            return true;
        }
        if (args.length == 0) {
            if (sender instanceof Player) openGui((Player) sender);
            else sendHelp(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "on":
            case "off":
            case "toggle": {
                if (args.length < 2) { sendHelp(sender); break; }
                String world = args[1];
                boolean open;
                if (args[0].equalsIgnoreCase("toggle")) open = manager.toggle(world);
                else {
                    open = args[0].equalsIgnoreCase("on");
                    manager.setOpen(world, open);
                }
                String path = open ? "enabled" : "disabled";
                String def = open ? "&a已开启世界 &e{world} &a的进入权限"
                                  : "&c已关闭世界 &e{world} &c的进入权限";
                sender.sendMessage(manager.message(path, def, world, envOf(world)));
                break;
            }
            case "list": {
                sender.sendMessage(manager.message("list-header", "&a=== 世界维度开关状态 ===", null, null));
                for (String w : manager.listWorlds()) {
                    boolean open = manager.isOpen(w);
                    String path = open ? "list-on" : "list-off";
                    String def = open ? "&a[开] &f{world} &7({env})" : "&c[关] &f{world} &7({env})";
                    sender.sendMessage(manager.message(path, def, w, envOf(w)));
                }
                break;
            }
            case "reload":
                plugin.reloadConfig();
                sender.sendMessage(manager.message("reloaded", "&a配置已重载", null, null));
                break;
            default:
                sendHelp(sender);
        }
        return true;
    }

    /** 世界不存在时用"未知"占位 */
    private String envOf(String worldName) {
        World w = manager.resolveWorld(worldName);
        return manager.envName(w);
    }

    private void sendHelp(CommandSender s) {
        s.sendMessage(ChatColor.GOLD + "=== 世界维度开关（WorldDimensions）===");
        s.sendMessage(ChatColor.WHITE + "/wdim &7- 打开可视化开关 GUI");
        s.sendMessage(ChatColor.WHITE + "/wdim on <世界> &7- 开启世界进入");
        s.sendMessage(ChatColor.WHITE + "/wdim off <世界> &7- 关闭世界进入");
        s.sendMessage(ChatColor.WHITE + "/wdim toggle <世界> &7- 切换开关");
        s.sendMessage(ChatColor.WHITE + "/wdim list &7- 列出所有世界开关状态");
        s.sendMessage(ChatColor.WHITE + "/wdim reload &7- 重载配置");
    }

    // ---------- 可视化 GUI ----------
    private String title() {
        FileConfiguration c = plugin.getConfig();
        String t = c.getString("gui.title", "&6&l世界维度开关");
        return ChatColor.translateAlternateColorCodes('&', t == null ? "&6&l世界维度开关" : t);
    }

    private Material material(boolean open) {
        FileConfiguration c = plugin.getConfig();
        String key = open ? "gui.material-on" : "gui.material-off";
        String def = open ? "LIME_STAINED_GLASS" : "RED_STAINED_GLASS";
        String name = c.getString(key, def);
        if (name == null) name = def;
        try { return Material.valueOf(name.toUpperCase(Locale.ROOT)); }
        catch (Exception ignored) { return open ? Material.LIME_STAINED_GLASS : Material.RED_STAINED_GLASS; }
    }

    private void openGui(Player p) {
        List<String> worlds = manager.listWorlds();
        int size = Math.max(9, ((worlds.size() / 9) + 1) * 9);
        if (size > 54) size = 54;
        Inventory inv = Bukkit.createInventory(null, size, title());
        int i = 0;
        for (String w : worlds) {
            if (i >= size) break;
            boolean open = manager.isOpen(w);
            World loaded = manager.resolveWorld(w);
            String env = manager.envName(loaded);
            ItemStack item = new ItemStack(material(open));
            ItemMeta m = item.getItemMeta();
            if (m != null) {
                m.setDisplayName((open ? ChatColor.GREEN + "✔ " : ChatColor.RED + "✘ ") + ChatColor.WHITE + w);
                m.setLore(Arrays.asList(
                        ChatColor.GRAY + "维度: " + ChatColor.YELLOW + env,
                        ChatColor.GRAY + "状态: " + (open ? ChatColor.GREEN + "开启（可进入）"
                                                         : ChatColor.RED + "关闭（禁止进入）"),
                        open ? ChatColor.YELLOW + "点击 → 关闭" : ChatColor.YELLOW + "点击 → 开启"));
                item.setItemMeta(m);
            }
            inv.setItem(i++, item);
        }
        p.openInventory(inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!e.getView().getTitle().equals(title())) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        if (!p.hasPermission(PERM)) { p.closeInventory(); return; }
        ItemStack cur = e.getCurrentItem();
        if (cur == null || cur.getItemMeta() == null || cur.getItemMeta().getDisplayName() == null) return;
        String dn = ChatColor.stripColor(cur.getItemMeta().getDisplayName());
        if (dn == null || dn.isEmpty()) return;
        // 去掉状态图标前缀（✔/✘）
        String world = dn.replaceFirst("^[✔✘]\\s*", "").trim();
        if (world.isEmpty()) return;
        boolean now = manager.toggle(world);
        p.sendMessage(manager.message(now ? "enabled" : "disabled",
                now ? "&a已开启世界 &e{world} &a的进入权限" : "&c已关闭世界 &e{world} &c的进入权限",
                world, envOf(world)));
        openGui(p); // 刷新 GUI
    }
}
