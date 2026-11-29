package sh.pcx.worldteleport;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * /worldteleport（/wt）传送命令 + GUI。
 * 所有参数（标题/行数/材质/消息/冷却/权限/世界限制）来自 config.yml。
 * 兼容菜单：所有功能都有纯命令形式，可被 uxmEssentials 菜单的
 *   click { left = ["command:wt spawn <世界>", "close"] }
 * 直接调用。
 */
public class TeleportCommand implements CommandExecutor, Listener {

    private final TeleportPlugin plugin;
    private final TeleportManager manager;

    private final java.util.Set<UUID> pendingCoords = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, Long> cooldowns = new ConcurrentHashMap<>();

    private String title = "传送菜单";
    private int respawnSlot = 45, coordsSlot = 46, setrespawnSlot = 47;

    public TeleportCommand(TeleportPlugin plugin, TeleportManager manager) {
        this.plugin = plugin;
        this.manager = manager;
        refreshTitle();
    }

    private void refreshTitle() {
        this.title = ChatColor.translateAlternateColorCodes('&',
                plugin.getConfig().getString("gui.gui-title", "&9&l传送菜单"));
    }

    // ---------- 消息 ----------
    private void send(CommandSender s, String key, String... kv) {
        String raw = plugin.getConfig().getString("messages." + key, key);
        String out = ChatColor.translateAlternateColorCodes('&', raw);
        for (int i = 0; i + 1 < kv.length; i += 2) out = out.replace("{" + kv[i] + "}", kv[i + 1]);
        s.sendMessage(out);
    }

    // ---------- 冷却 ----------
    private boolean checkCooldown(Player p) {
        int sec = plugin.getConfig().getInt("cooldown.cooldown-seconds", 0);
        if (sec <= 0) return true;
        String perm = plugin.getConfig().getString("cooldown.cooldown-bypass-permission", "worldteleport.bypass.cooldown");
        if (perm != null && !perm.isEmpty() && p.hasPermission(perm)) return true;
        Long last = cooldowns.get(p.getUniqueId());
        long now = System.currentTimeMillis();
        if (last != null && now - last < sec * 1000L) {
            long remain = (sec * 1000L - (now - last) + 999) / 1000;
            send(p, "cooldown", "seconds", String.valueOf(remain));
            return false;
        }
        return true;
    }

    private void markCooldown(Player p) {
        if (plugin.getConfig().getInt("cooldown.cooldown-seconds", 0) > 0)
            cooldowns.put(p.getUniqueId(), System.currentTimeMillis());
    }

    // ---------- 权限开关 ----------
    private boolean allow(String key, boolean def) { return plugin.getConfig().getBoolean("permissions." + key, def); }

    private void deny(Player p) { send(p, "denied"); }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player) openMain((Player) sender); else sendHelp(sender);
            return true;
        }
        if (!sender.hasPermission("worldteleport.use")) { send(sender, "denied"); return true; }

        String sub = args[0].toLowerCase(Locale.ROOT);

        // ---------- 控制台分支：须在末尾指定目标玩家名 ----------
        if (!(sender instanceof Player)) {
            if (!plugin.getConfig().getBoolean("settings.allow-console", false)) {
                send(sender, "console-denied");
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[args.length - 1]);
            if (target == null) {
                if ((sub.equals("spawn") && args.length >= 3) || (sub.equals("coords") && args.length >= 5))
                    send(sender, "player-not-found", "player", args[args.length - 1]);
                else
                    send(sender, "console-need-target");
                return true;
            }
            if (sub.equals("spawn") && args.length >= 3) {
                String world = args[1];
                if (!manager.worldExists(world)) send(sender, "world-not-found", "world", world);
                else if (manager.isWorldBlacklisted(world)) send(sender, "world-blacklisted", "world", world);
                else if (manager.toWorldSpawn(target, world)) send(sender, "sent-to-spawn", "world", world);
                else send(sender, "teleport-failed");
            } else if (sub.equals("coords") && args.length >= 5) {
                try {
                    double x = Double.parseDouble(args[2]);
                    double y = Double.parseDouble(args[3]);
                    double z = Double.parseDouble(args[4]);
                    Float yaw = args.length >= 7 ? Float.parseFloat(args[5]) : null;
                    Float pitch = args.length >= 7 ? Float.parseFloat(args[6]) : null;
                    doCoords(sender, target, args[1], x, y, z, yaw, pitch);
                } catch (NumberFormatException ex) { send(sender, "coords-invalid"); }
            } else {
                send(sender, "console-need-target");
            }
            return true;
        }

        // ---------- 玩家分支 ----------
        Player p = (Player) sender;
        switch (sub) {
            case "spawn": {
                String world = args.length >= 2 ? args[1] : p.getWorld().getName();
                if (!manager.worldExists(world)) { send(p, "world-not-found", "world", world); break; }
                if (manager.isWorldBlacklisted(world)) { send(p, "world-blacklisted", "world", world); break; }
                if (!checkCooldown(p)) break;
                if (manager.toWorldSpawn(p, world)) { markCooldown(p); send(p, "sent-to-spawn", "world", world); }
                else send(p, "teleport-failed");
                break;
            }
            case "respawn": {
                if (allow("respawn-world-limit", false)) {
                    Location rl = p.getRespawnLocation();
                    if (rl != null && !rl.getWorld().equals(p.getWorld())) {
                        send(p, "respawn-world-restricted");
                        break;
                    }
                }
                if (!checkCooldown(p)) break;
                if (manager.toRespawn(p)) { markCooldown(p); send(p, "sent-to-respawn"); }
                else send(p, "teleport-failed");
                break;
            }
            case "setrespawn": {
                if (!allow("allow-setrespawn", true)) { deny(p); break; }
                if (!checkCooldown(p)) break;
                if (manager.setRespawn(p, p.getLocation())) { markCooldown(p); send(p, "respawn-set"); }
                else send(p, "setrespawn-failed");
                break;
            }
            case "coords": {
                if (!allow("allow-coords", true)) { deny(p); break; }
                if (args.length < 5) { send(p, "coords-format-error"); break; }
                handleCoords(p, args);
                break;
            }
            case "input": {
                if (!allow("allow-coords", true)) { deny(p); break; }
                pendingCoords.add(p.getUniqueId());
                p.closeInventory();
                send(p, "input-prompt");
                break;
            }
            default:
                sendHelp(sender);
        }
        return true;
    }

    private String fmt(double v) { return String.valueOf(v); }

    /** 统一的坐标传送：校验世界/黑名单/Y 范围/冷却，并给出对应提示（玩家与控制台共用） */
    private void doCoords(CommandSender sender, Player p, String world, double x, double y, double z, Float yaw, Float pitch) {
        if (!manager.worldExists(world)) { send(sender, "world-not-found", "world", world); return; }
        if (manager.isWorldBlacklisted(world)) { send(sender, "world-blacklisted", "world", world); return; }
        double lo = manager.minY(), hi = manager.maxY();
        if (y < lo || y > hi) {
            if (!plugin.getConfig().getBoolean("settings.coords-clamp-to-world", true)) {
                send(sender, "coords-out-of-range", "min", fmt(lo), "max", fmt(hi));
                return;
            }
            y = Math.max(lo, Math.min(hi, y));
            send(sender, "coords-clamped", "min", fmt(lo), "max", fmt(hi), "y", fmt(y));
        }
        if (sender instanceof Player && !checkCooldown(p)) return;
        if (manager.toCoords(p, world, x, y, z, yaw, pitch)) {
            if (sender instanceof Player) markCooldown(p);
            send(sender, "sent-to-coords", "world", world, "x", fmt(x), "y", fmt(y), "z", fmt(z));
        } else send(sender, "teleport-failed");
    }

    private void handleCoords(Player p, String[] args) {
        try {
            double x = Double.parseDouble(args[2]);
            double y = Double.parseDouble(args[3]);
            double z = Double.parseDouble(args[4]);
            Float yaw = args.length > 5 ? Float.parseFloat(args[5]) : null;
            Float pitch = args.length > 6 ? Float.parseFloat(args[6]) : null;
            doCoords(p, p, args[1], x, y, z, yaw, pitch);
        } catch (NumberFormatException ex) {
            send(p, "coords-invalid");
        }
    }

    // ---------- GUI ----------
    private Material mat(String key, String def) {
        String n = plugin.getConfig().getString("gui.materials." + key, def);
        try { return Material.valueOf(n.toUpperCase(Locale.ROOT)); }
        catch (Exception e) { return Material.valueOf(def); }
    }

    private ItemStack item(Material m, String display, List<String> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(display);
            if (lore != null && !lore.isEmpty()) meta.setLore(lore);
            it.setItemMeta(meta);
        }
        return it;
    }

    private void openMain(Player p) {
        refreshTitle();
        int rows = Math.max(3, Math.min(6, plugin.getConfig().getInt("gui.gui-rows", 6)));
        int size = rows * 9;
        respawnSlot = size - 9;
        coordsSlot = size - 8;
        setrespawnSlot = size - 7;

        Inventory inv = Bukkit.createInventory(null, size, title);
        boolean showEnv = plugin.getConfig().getBoolean("gui.show-world-environment", true);

        int i = 0;
        for (String w : WorldLister.list(plugin, true)) {
            if (i >= respawnSlot) break;
            World world = Bukkit.getWorld(w);
            List<String> lore = new ArrayList<>();
            if (showEnv) lore.add(ChatColor.GRAY + "环境: " + (world == null ? "未加载" : world.getEnvironment().name()));
            lore.add(world == null ? ChatColor.GRAY + "世界未加载，不能传送"
                                   : ChatColor.YELLOW + "点击传送到该世界出生点");
            inv.setItem(i++, item(mat("world-item", "END_PORTAL_FRAME"),
                    ChatColor.AQUA + w, lore));
        }

        inv.setItem(respawnSlot, item(mat("respawn", "RED_BED"), ChatColor.GOLD + "传送到我的重生点",
                Collections.singletonList(ChatColor.GRAY + "床/重生锚位置，未设置则世界出生点")));
        inv.setItem(coordsSlot, item(mat("coords", "COMPASS"), ChatColor.GREEN + "传送到坐标",
                Collections.singletonList(ChatColor.GRAY + "点击后在聊天输入: 世界 x y z")));
        inv.setItem(setrespawnSlot, item(mat("setrespawn", "BEACON"), ChatColor.LIGHT_PURPLE + "设置重生点到当前位置",
                Collections.singletonList(ChatColor.GRAY + "将个人重生点设为当前位置")));

        Material filler = mat("filler", "GRAY_STAINED_GLASS_PANE");
        if (filler != Material.AIR) {
            ItemStack f = item(filler, " ", null);
            for (int s = 0; s < size; s++) if (inv.getItem(s) == null) inv.setItem(s, f);
        }
        p.openInventory(inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!title.equals(e.getView().getTitle())) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        int raw = e.getRawSlot();
        ItemStack cur = e.getCurrentItem();
        String dn = cur != null && cur.getItemMeta() != null && cur.getItemMeta().getDisplayName() != null
                ? ChatColor.stripColor(cur.getItemMeta().getDisplayName()) : "";
        if (raw == respawnSlot) {
            p.closeInventory();
            if (allow("respawn-world-limit", false)) {
                Location rl = p.getRespawnLocation();
                if (rl != null && !rl.getWorld().equals(p.getWorld())) { send(p, "respawn-world-restricted"); return; }
            }
            if (!checkCooldown(p)) return;
            if (manager.toRespawn(p)) { markCooldown(p); send(p, "sent-to-respawn"); }
            else send(p, "teleport-failed");
            return;
        }
        if (raw == coordsSlot) {
            if (!allow("allow-coords", true)) { deny(p); return; }
            pendingCoords.add(p.getUniqueId()); p.closeInventory(); send(p, "input-prompt"); return;
        }
        if (raw == setrespawnSlot) {
            if (!allow("allow-setrespawn", true)) { deny(p); return; }
            p.closeInventory();
            if (!checkCooldown(p)) return;
            if (manager.setRespawn(p, p.getLocation())) { markCooldown(p); send(p, "respawn-set"); }
            else send(p, "setrespawn-failed");
            return;
        }
        if (dn.isEmpty()) return;
        p.closeInventory();
        if (!manager.worldExists(dn)) { send(p, "world-not-found", "world", dn); return; }
        if (manager.isWorldBlacklisted(dn)) { send(p, "world-blacklisted", "world", dn); return; }
        if (!checkCooldown(p)) return;
        if (manager.toWorldSpawn(p, dn)) { markCooldown(p); send(p, "sent-to-spawn", "world", dn); }
        else send(p, "teleport-failed");
    }

    // ---------- 坐标聊天输入 ----------
    @EventHandler(priority = EventPriority.MONITOR)
    public void onAsyncChat(AsyncChatEvent e) {
        if (!pendingCoords.contains(e.getPlayer().getUniqueId())) return;
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        e.setCancelled(true);
        pendingCoords.remove(e.getPlayer().getUniqueId());
        handleCoordInput(e.getPlayer(), text);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLegacyChat(AsyncPlayerChatEvent e) {
        if (!pendingCoords.contains(e.getPlayer().getUniqueId())) return;
        String text = e.getMessage().trim();
        e.setCancelled(true);
        pendingCoords.remove(e.getPlayer().getUniqueId());
        handleCoordInput(e.getPlayer(), text);
    }

    private void handleCoordInput(Player p, String text) {
        if (text.equalsIgnoreCase("cancel")) { send(p, "input-cancelled"); return; }
        String[] parts = text.split("\\s+");
        if (parts.length < 4) { send(p, "coords-format-error"); return; }
        try {
            double x = Double.parseDouble(parts[1]);
            double y = Double.parseDouble(parts[2]);
            double z = Double.parseDouble(parts[3]);
            doCoords(p, p, parts[0], x, y, z, null, null);
        } catch (NumberFormatException ex) {
            send(p, "coords-invalid");
        }
    }

    private void sendHelp(CommandSender s) {
        send(s, "help-title");
        for (String line : plugin.getConfig().getStringList("messages.help-lines"))
            s.sendMessage(ChatColor.translateAlternateColorCodes('&', line));
    }
}
