package sh.pcx.worldisolation;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** /worldisolation (/wi) 命令：查看/切换组信息、重载、重置玩家某组数据、GUI 概览。 */
public final class IsolationCommand implements CommandExecutor, Listener {

    private final IsolationPlugin plugin;
    private final IsolationConfig config;
    private final PlayerDataStore store;
    private final String guiTitle = ChatColor.translateAlternateColorCodes('&', "&b&l世界隔离 · 数据组");

    public IsolationCommand(IsolationPlugin plugin, IsolationConfig config, PlayerDataStore store) {
        this.plugin = plugin;
        this.config = config;
        this.store = store;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!s.hasPermission("worldisolation.use")) {
            s.sendMessage(config.message("no-permission", "&c你没有权限使用此命令。"));
            return true;
        }
        if (args.length == 0) {
            if (s instanceof Player) openGui((Player) s);
            else help(s);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "info": info(s); break;
            case "groups": listGroups(s); break;
            case "reload":
                plugin.reloadConfig();
                s.sendMessage(config.message("reloaded", "&a配置已重载。"));
                break;
            case "inspect": inspect(s, args); break;
            case "reset": reset(s, args); break;
            default: help(s);
        }
        return true;
    }

    private void help(CommandSender s) {
        s.sendMessage(config.message("help-header", "&b世界隔离 /wi 命令："));
        s.sendMessage(ChatColor.GRAY + "/wi info &7- 查看当前状态");
        s.sendMessage(ChatColor.GRAY + "/wi groups &7- 列出所有隔离组");
        s.sendMessage(ChatColor.GRAY + "/wi reload &7- 重载配置");
        s.sendMessage(ChatColor.GRAY + "/wi inspect <玩家> [组] &7- 查看玩家某组数据");
        s.sendMessage(ChatColor.GRAY + "/wi reset <玩家> <组> &7- 重置玩家某组数据");
    }

    private void info(CommandSender s) {
        s.sendMessage(config.message("info-header", "&b当前隔离状态："));
        s.sendMessage(ChatColor.GRAY + "总开关: " + (config.enabled() ? "&a开启" : "&c关闭"));
        s.sendMessage(ChatColor.GRAY + "隔离项: 背包" + onOff(config.isolateInventory())
                + " 末影箱" + onOff(config.isolateEnderChest())
                + " 经验" + onOff(config.isolateExp())
                + " 游戏模式" + onOff(config.isolateGamemode())
                + " 生命" + onOff(config.isolateHealth())
                + " 饥饿" + onOff(config.isolateHunger())
                + " 药水" + onOff(config.isolatePotionEffects()));
        if (s instanceof Player) {
            Player p = (Player) s;
            s.sendMessage(ChatColor.GRAY + "你的世界: " + ChatColor.YELLOW + p.getWorld().getName()
                    + ChatColor.GRAY + " -> 组 " + ChatColor.YELLOW
                    + config.groupOf(p.getWorld().getName()));
        }
    }

    private String onOff(boolean b) {
        return b ? ChatColor.GREEN + "开" : ChatColor.RED + "关";
    }

    private void listGroups(CommandSender s) {
        s.sendMessage(config.message("group-list-header", "&b隔离组列表："));
        for (String g : config.groupNames()) {
            List<String> worlds = config.worldsOfGroup(g);
            s.sendMessage(ChatColor.YELLOW + g + ChatColor.GRAY + " : "
                    + (worlds.isEmpty() ? "（未关联世界/默认组）" : String.join(", ", worlds)));
        }
    }

    private void inspect(CommandSender s, String[] args) {
        if (args.length < 2) {
            s.sendMessage(ChatColor.RED + "用法: /wi inspect <玩家> [组]");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            s.sendMessage(ChatColor.RED + "玩家不在线: " + args[1]);
            return;
        }
        UUID uuid = target.getUniqueId();
        String group = args.length >= 3 ? args[2].toLowerCase(Locale.ROOT)
                : store.activeGroup(uuid);
        if (group == null) {
            s.sendMessage(ChatColor.RED + "该玩家暂无激活组，请指定组名。");
            return;
        }
        GroupData d = store.peek(uuid, group);
        if (d == null) {
            s.sendMessage(ChatColor.RED + "玩家 " + target.getName() + " 在组 " + group + " 无数据。");
            return;
        }
        s.sendMessage(config.message("inspect-header", "&b玩家数据："));
        s.sendMessage(ChatColor.GRAY + "玩家: " + ChatColor.YELLOW + target.getName()
                + ChatColor.GRAY + "  组: " + ChatColor.YELLOW + group);
        s.sendMessage(ChatColor.GRAY + "背包物品种类: " + ChatColor.YELLOW + d.storageCount()
                + ChatColor.GRAY + "  等级: " + ChatColor.YELLOW + d.expLevel()
                + ChatColor.GRAY + "  模式: " + ChatColor.YELLOW + d.gameMode());
    }

    private void reset(CommandSender s, String[] args) {
        if (args.length < 3) {
            s.sendMessage(ChatColor.RED + "用法: /wi reset <玩家> <组>");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            s.sendMessage(ChatColor.RED + "玩家不在线: " + args[1]);
            return;
        }
        String group = args[2].toLowerCase(Locale.ROOT);
        store.resetGroup(target.getUniqueId(), group);
        s.sendMessage(config.message("reset-done", "&a已重置玩家 {player} 在组 {group} 的数据。")
                .replace("{player}", target.getName()).replace("{group}", group));
    }

    // ---------- GUI 概览 ----------
    private void openGui(Player p) {
        Inventory inv = Bukkit.createInventory(null, 27, guiTitle);
        ItemStack glass = new ItemStack(org.bukkit.Material.BLUE_STAINED_GLASS_PANE);
        ItemMeta gm = glass.getItemMeta();
        if (gm != null) gm.setDisplayName(" ");
        glass.setItemMeta(gm);
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, glass);

        int slot = 0;
        for (String g : config.groupNames()) {
            if (slot >= inv.getSize() - 1) break;
            List<String> worlds = config.worldsOfGroup(g);
            ItemStack item = new ItemStack(org.bukkit.Material.CHEST);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(ChatColor.YELLOW + g);
                meta.setLore(Arrays.asList(
                        ChatColor.GRAY + "世界: " + (worlds.isEmpty() ? "默认组" : String.join(", ", worlds)),
                        ChatColor.GRAY + "当前组: " + store.activeGroup(p.getUniqueId())));
                item.setItemMeta(meta);
            }
            inv.setItem(slot++, item);
        }
        p.openInventory(inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!guiTitle.equals(e.getView().getTitle())) return;
        e.setCancelled(true);
    }
}
