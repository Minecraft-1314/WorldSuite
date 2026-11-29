package sh.pcx.worldcore;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** /worldcore（/wc）世界管理命令 + 传送 GUI。全部中文提示，全部文本来自 config.yml。 */
public class CoreCommand implements CommandExecutor, Listener {

    private final WorldCorePlugin plugin;
    private final WorldManager manager;
    private final ConfigHelper cfg;
    /** 玩家 -> (格子 -> 世界名)，Folia 多区域线程并发，必须线程安全 */
    private final Map<UUID, Map<Integer, String>> slotWorlds = new ConcurrentHashMap<>();

    public CoreCommand(WorldCorePlugin plugin, WorldManager manager) {
        this.plugin = plugin;
        this.manager = manager;
        this.cfg = manager.config();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player) openGui((Player) sender);
            else sendHelp(sender);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "list":
                listWorlds(sender);
                break;
            case "create":
            case "import":
            case "load":
                handleCreate(sender, args, sub);
                break;
            case "unload":
                if (args.length < 2) { msg(sender, cfg.message("usage-unload")); break; }
                final String uname = args[1];
                // 未显式给出 save/nosave 时采用配置 settings.unload-save 作为默认值
                final boolean save = args.length < 3
                        ? cfg.getBoolean("settings.unload-save", true)
                        : !args[2].equalsIgnoreCase("nosave");
                Bukkit.getGlobalRegionScheduler().execute(plugin, () -> {
                    if (cfg.isProtected(manager.resolveName(uname), manager.getMainWorldName())) {
                        msg(sender, cfg.message("protected", "{world}", uname));
                        return;
                    }
                    boolean ok = manager.unloadWorld(uname, save);
                    msg(sender, ok ? cfg.message("unloaded", "{world}", uname)
                                   : cfg.message("unload-failed", "{world}", uname));
                });
                break;
            case "delete":
                if (args.length < 2) { msg(sender, cfg.message("usage-delete")); break; }
                final String dname = args[1];
                final boolean confirmed = args.length > 2 && args[2].equalsIgnoreCase("--confirm");
                Bukkit.getGlobalRegionScheduler().execute(plugin, () -> {
                    if (cfg.getBoolean("settings.require-confirm", true) && !confirmed) {
                        msg(sender, cfg.message("confirm-required", "{world}", dname));
                        return;
                    }
                    if (cfg.isProtected(manager.resolveName(dname), manager.getMainWorldName())) {
                        msg(sender, cfg.message("protected", "{world}", dname));
                        return;
                    }
                    boolean ok = manager.deleteWorld(dname);
                    msg(sender, ok ? cfg.message("deleted", "{world}", dname)
                                   : cfg.message("delete-failed", "{world}", dname));
                });
                break;
            case "alias":
                handleAlias(sender, args);
                break;
            case "tp":
                if (!(sender instanceof Player)) { msg(sender, cfg.message("player-only")); break; }
                if (args.length < 2) { msg(sender, cfg.message("usage-tp")); break; }
                final String tname = args[1];
                if (!cfg.isWorldAllowed(manager.resolveName(tname))) {
                    msg(sender, cfg.message("blocked", "{world}", tname));
                    break;
                }
                manager.teleportToWorld((Player) sender, tname);
                break;
            case "reload":
                plugin.reloadConfig();
                manager.loadAliasesPublic();
                msg(sender, cfg.message("reload-done", "{count}", String.valueOf(manager.getAliases().size())));
                break;
            default:
                sendHelp(sender);
        }
        return true;
    }

    /** create/import/load 共用逻辑；import 特殊校验 create-world-on-import。 */
    private void handleCreate(CommandSender sender, String[] args, String sub) {
        if (args.length < 2) { msg(sender, cfg.message("usage-create")); return; }
        final String name = args[1];
        final String env = args.length > 2 ? args[2] : "";
        final Long seed = args.length > 3 ? parseLongOrNull(args[3]) : null;
        final String gen = args.length > 4 ? join(args, 4) : null;
        Bukkit.getGlobalRegionScheduler().execute(plugin, () -> {
            if (!cfg.isWorldAllowed(name)) {
                msg(sender, cfg.message("blocked", "{world}", name));
                return;
            }
            if ("import".equals(sub) && manager.getWorld(name) == null && !manager.worldFolderExists(name)
                    && !cfg.getBoolean("settings.create-world-on-import", true)) {
                msg(sender, cfg.message("import-disabled", "{world}", name));
                return;
            }
            boolean wasNew = manager.getWorld(name) == null;
            World w = manager.createWorld(name, env, seed, gen);
            if (w == null && manager.getWorld(name) == null) {
                int max = cfg.getInt("settings.max-worlds", 0);
                msg(sender, max > 0 && cfg.isWorldAllowed(name) && Bukkit.getWorlds().size() >= max
                        ? cfg.message("max-worlds", "{max}", String.valueOf(max))
                        : cfg.message("world-not-found", "{world}", name));
                return;
            }
            if ("load".equals(sub) && wasNew) {
                msg(sender, cfg.message("loaded", "{world}", w.getName()));
            } else {
                msg(sender, cfg.message("created", "{world}", w.getName()));
            }
        });
    }

    private void handleAlias(CommandSender sender, String[] args) {
        if (args.length >= 4 && args[1].equalsIgnoreCase("set")) {
            manager.setAlias(args[2], args[3]);
            msg(sender, cfg.message("alias-set", "{alias}", args[3], "{world}", args[2],
                    "{sep}", cfg.aliasSeparator()));
        } else if (args.length >= 3 && args[1].equalsIgnoreCase("remove")) {
            manager.removeAlias(args[2]);
            msg(sender, cfg.message("alias-removed", "{alias}", args[2]));
        } else if (args.length >= 2 && args[1].equalsIgnoreCase("list")) {
            Map<String, String> a = manager.getAliases();
            if (a.isEmpty()) msg(sender, cfg.message("alias-none"));
            else a.forEach((k, v) -> msg(sender, ChatColor.WHITE + k + ChatColor.GRAY + " "
                    + cfg.aliasSeparator() + " " + ChatColor.WHITE + v));
        } else {
            msg(sender, cfg.message("usage-alias"));
        }
    }

    private void listWorlds(CommandSender sender) {
        List<String> worlds = WorldLister.list(plugin, true);
        msg(sender, cfg.message("list-header", "{count}", String.valueOf(worlds.size())));
        String main = manager.getMainWorldName();
        String aliasSep = cfg.aliasSeparator();
        for (String w : worlds) {
            World world = manager.getWorld(w);
            String env = world == null ? "?" : world.getEnvironment().name();
            int players = world == null ? 0 : world.getPlayers().size();
            String alias = "";
            for (Map.Entry<String, String> e : manager.getAliases().entrySet()) {
                if (cfg.same(e.getValue(), w)) {
                    alias = cfg.message("list-alias", "{alias}", e.getKey());
                    break;
                }
            }
            msg(sender, cfg.message("list-entry",
                    "{world}", w,
                    "{main}", cfg.same(main, w) ? cfg.message("list-main-tag") : "",
                    "{env}", env,
                    "{players}", String.valueOf(players),
                    "{alias}", alias));
        }
        Map<String, String> a = manager.getAliases();
        if (!a.isEmpty()) msg(sender, cfg.message("alias-count", "{count}", String.valueOf(a.size())));
    }

    // ---------- GUI ----------
    private String title() {
        return ChatColor.translateAlternateColorCodes('&', cfg.getString("settings.gui-title", "&5&l世界管理"));
    }

    private int guiRows() {
        int rows = cfg.getInt("settings.gui-rows", 54);
        if (rows < 1 || rows > 6) rows = 6;
        return rows * 9;
    }

    /** 材质名容错：无效材质回退到默认。 */
    private Material material(String path, String def) {
        String raw = cfg.getString(path, def);
        Material m = Material.matchMaterial(raw);
        return m == null ? Material.matchMaterial(def) : m;
    }

    private void openGui(Player player) {
        Inventory inv = Bukkit.createInventory(null, guiRows(), title());
        Map<Integer, String> slots = new ConcurrentHashMap<>();
        List<String> worlds = WorldLister.list(plugin, true);
        int capacity = guiRows();
        String worldMat = cfg.getString("settings.material-world", "BOOK");
        String currentMat = cfg.getString("settings.material-current", "GRASS_BLOCK");
        boolean showEnv = cfg.getBoolean("settings.show-environment", true);
        boolean showPlayers = cfg.getBoolean("settings.show-player-count", true);
        int i = 0;
        for (String w : worlds) {
            if (i >= capacity) break;
            World world = manager.getWorld(w);
            boolean current = world != null && world.equals(player.getWorld());
            Material mat = material(current ? "settings.material-current" : "settings.material-world",
                    current ? currentMat : worldMat);
            ItemStack item = new ItemStack(mat);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName((current ? ChatColor.YELLOW : ChatColor.AQUA) + w);
                List<String> lore = new ArrayList<>();
                if (showEnv) lore.add(ChatColor.GRAY + "环境: " + (world == null ? "?" : world.getEnvironment().name()));
                if (showPlayers) lore.add(ChatColor.GRAY + "玩家数: " + (world == null ? "?" : String.valueOf(world.getPlayers().size())));
                lore.add(ChatColor.translateAlternateColorCodes('&',
                        cfg.getString("settings.gui-lore-click", "&e点击传送到此世界")));
                meta.setLore(lore);
                item.setItemMeta(meta);
            }
            inv.setItem(i, item);
            slots.put(i, w);
            i++;
        }

        // 帮助按钮
        ItemStack help = new ItemStack(material("settings.material-help", "PAPER"));
        ItemMeta hm = help.getItemMeta();
        if (hm != null) {
            hm.setDisplayName(cfg.message("gui-help-title"));
            hm.setLore(cfg.settingMessageList("settings.gui-help-lore"));
            help.setItemMeta(hm);
        }
        int helpSlot = clipSlot(cfg.getInt("settings.gui-help-slot", 49), capacity);
        inv.setItem(helpSlot, help);

        // 更多/创建按钮：世界超出容量或允许继续创建时显示
        if (i >= capacity || cfg.getBoolean("settings.create-world-on-import", true)) {
            ItemStack add = new ItemStack(material("settings.material-add", "NETHER_STAR"));
            ItemMeta am = add.getItemMeta();
            if (am != null) {
                am.setDisplayName(cfg.message("gui-add-title"));
                List<String> lore = new ArrayList<>();
                if (i < worlds.size()) lore.add(cfg.message("gui-not-shown", "{count}", String.valueOf(worlds.size() - i)));
                lore.add(ChatColor.GRAY + "/wc create <名> [环境] [种子] [生成器]");
                am.setLore(lore);
                add.setItemMeta(am);
            }
            inv.setItem(clipSlot(cfg.getInt("settings.gui-add-slot", 50), capacity), add);
        }
        slotWorlds.put(player.getUniqueId(), slots);
        player.openInventory(inv);
    }

    private int clipSlot(int slot, int capacity) {
        if (slot < 0 || slot >= capacity) return capacity - 1;
        return slot;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!title().equals(e.getView().getTitle())) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        Map<Integer, String> slots = slotWorlds.get(p.getUniqueId());
        if (slots == null) return;
        String world = slots.get(e.getRawSlot());
        if (world == null) return;
        p.closeInventory();
        // Folia：传送必须在玩家所属 region 线程执行
        p.getScheduler().execute(plugin, () -> manager.teleportToWorld(p, world),
                () -> msg(p, cfg.message("tp-failed", "{world}", world)), 1L);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getPlayer() instanceof Player) slotWorlds.remove(e.getPlayer().getUniqueId());
    }

    // ---------- 工具 ----------
    private Long parseLongOrNull(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException ex) { return null; }
    }

    private String join(String[] args, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < args.length; i++) { if (i > from) sb.append(' '); sb.append(args[i]); }
        return sb.toString();
    }

    private void sendHelp(CommandSender s) {
        for (String line : cfg.messageList("help")) msg(s, line);
    }

    public void clearPlayer(UUID uuid) { slotWorlds.remove(uuid); }

    private void msg(CommandSender s, String text) {
        s.sendMessage(ChatColor.translateAlternateColorCodes('&', text));
    }
}
