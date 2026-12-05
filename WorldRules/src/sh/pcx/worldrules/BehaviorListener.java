package sh.pcx.worldrules;

import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.*;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 世界行为限制监听器：按世界 rules.yml 中的规则名精确匹配阻止行为。
 * 需要 config.yml settings.behavior-control.enabled=true（默认开启）。
 * 管理员权限 worldrules.bypass 或仅创造模式可配置豁免。
 */
public class BehaviorListener implements Listener {

    /** 全部行为规则键 -> {中文名, 中文描述} */
    public static final Map<String, String[]> INFO = buildInfo();
    public static final List<String> ALL_KEYS = new ArrayList<>(INFO.keySet());

    private final Plugin plugin;
    private final RuleManager rules;
    // 玩家聊天判定缓存：在同步事件中更新，供异步聊天事件安全读取（Folia 合规，不触碰玩家状态）
    private static final class ChatCtx {
        final String world;
        final boolean bypass;
        ChatCtx(String world, boolean bypass) { this.world = world; this.bypass = bypass; }
    }
    private final Map<UUID, ChatCtx> chatCache = new ConcurrentHashMap<>();

    public BehaviorListener(Plugin plugin, RuleManager rules) {
        this.plugin = plugin;
        this.rules = rules;
    }

    private void refreshCache(Player p) {
        chatCache.put(p.getUniqueId(), new ChatCtx(
                p.getWorld().getName(),
                p.hasPermission("worldrules.bypass")
                        || (plugin.getConfig().getBoolean("settings.behavior-control.creative-bypass", false)
                            && p.getGameMode() == GameMode.CREATIVE)));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoinCache(PlayerJoinEvent e) { refreshCache(e.getPlayer()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChangeCache(PlayerChangedWorldEvent e) { refreshCache(e.getPlayer()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onGameModeCache(PlayerGameModeChangeEvent e) { refreshCache(e.getPlayer()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuitCache(PlayerQuitEvent e) { chatCache.remove(e.getPlayer().getUniqueId()); }

    public static String[] info(String key) {
        return INFO.getOrDefault(key, new String[]{key, key});
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("settings.behavior-control.enabled", true);
    }

    private boolean bypass(Player p) {
        if (p.hasPermission("worldrules.bypass")) return true;
        if (plugin.getConfig().getBoolean("settings.behavior-control.creative-bypass", false)
                && p.getGameMode() == GameMode.CREATIVE) return true;
        return false;
    }

    /** 规则键是否在该世界为 true */
    private boolean denied(World w, String key) {
        if (w == null) return false;
        Map<String, Object> r = rules.getRules(w.getName());
        Object v = r.get(key);
        if (v == null) return false;
        if (v instanceof Boolean) return (Boolean) v;
        return Boolean.parseBoolean(String.valueOf(v));
    }

    private void cancel(Event e, World w, String key, String action) {
        if (!(e instanceof org.bukkit.event.Cancellable)) return;
        ((org.bukkit.event.Cancellable) e).setCancelled(true);
        String msg = plugin.getConfig().getString("settings.behavior-control.deny-message",
                "&c你在该世界无法{action}！")
                .replace("{action}", action)
                .replace("{rule}", key);
        if (e instanceof PlayerEvent) {
            Player p = ((PlayerEvent) e).getPlayer();
            p.sendMessage(org.bukkit.ChatColor.translateAlternateColorCodes('&', msg));
        } else if (e instanceof org.bukkit.event.block.BlockBreakEvent) {
            ((org.bukkit.event.block.BlockBreakEvent) e).getPlayer().sendMessage(org.bukkit.ChatColor.translateAlternateColorCodes('&', msg));
        } else if (e instanceof org.bukkit.event.block.BlockPlaceEvent) {
            ((org.bukkit.event.block.BlockPlaceEvent) e).getPlayer().sendMessage(org.bukkit.ChatColor.translateAlternateColorCodes('&', msg));
        }
    }

    private String action(String key) {
        String[] i = INFO.get(key);
        return i == null ? key : i[0];
    }

    // ---- 方块类 ----
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-block-break")) cancel(e, p.getWorld(), "deny-block-break", action("deny-block-break"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-block-place")) cancel(e, p.getWorld(), "deny-block-place", action("deny-block-place"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        World w = p.getWorld();
        // deny-interact 为总开关：一旦开启，方块与实体交互均禁止
        if (denied(w, "deny-interact")) {
            cancel(e, w, "deny-interact", action("deny-interact"));
            return;
        }
        if (denied(w, "deny-interact-block") && (e.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK
                || e.getAction() == org.bukkit.event.block.Action.LEFT_CLICK_BLOCK)) {
            cancel(e, w, "deny-interact-block", action("deny-interact-block"));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-interact-entity")) cancel(e, p.getWorld(), "deny-interact-entity", action("deny-interact-entity"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockDamage(BlockDamageEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-block-break")) cancel(e, p.getWorld(), "deny-block-break", action("deny-block-break"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        if (!enabled()) return;
        if (denied(e.getBlock().getWorld(), "deny-explosions")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        if (!enabled()) return;
        if (denied(e.getEntity().getWorld(), "deny-explosions")) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakEvent e) {
        if (!enabled()) return;
        if (denied(e.getEntity().getWorld(), "deny-hanging-break")) e.setCancelled(true);
    }

    // ---- 物品类 ----
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-item-drop")) cancel(e, p.getWorld(), "deny-item-drop", action("deny-item-drop"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (!enabled()) return;
        if (!(e.getEntity() instanceof Player)) return;
        Player p = (Player) e.getEntity();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-item-pickup")) cancel(e, p.getWorld(), "deny-item-pickup", action("deny-item-pickup"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent e) {
        if (!enabled()) return;
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        if (bypass(p)) return;
        if (isBlockedContainer(e.getInventory().getType()) && denied(p.getWorld(), "deny-inventory-open")) {
            cancel(e, p.getWorld(), "deny-inventory-open", action("deny-inventory-open"));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent e) {
        if (!enabled()) return;
        if (!(e.getPlayer() instanceof Player)) return;
        Player p = (Player) e.getPlayer();
        if (bypass(p)) return;
        if (isBlockedContainer(e.getInventory().getType()) && denied(p.getWorld(), "deny-inventory-open")) {
            cancel(e, p.getWorld(), "deny-inventory-open", action("deny-inventory-open"));
        }
    }

    /** 容器类库存：箱子、末影箱、桶、漏斗、发射器、熔炉、工作台等 */
    private static boolean isBlockedContainer(InventoryType t) {
        switch (t) {
            case CHEST: case ENDER_CHEST: case BARREL: case HOPPER: case DISPENSER: case DROPPER:
            case FURNACE: case BLAST_FURNACE: case SMOKER: case WORKBENCH: case ANVIL:
            case ENCHANTING: case BREWING: case BEACON: case SHULKER_BOX: case LECTERN:
            case COMPOSTER: case GRINDSTONE: case STONECUTTER: case LOOM: case CARTOGRAPHY:
            case SMITHING: case MERCHANT:
                return true;
            default:
                return false;
        }
    }

    // ---- 战斗类 ----
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent e) {
        if (!enabled()) return;
        if (e.getDamager() instanceof Player) {
            Player p = (Player) e.getDamager();
            if (bypass(p)) return;
            World w = p.getWorld();
            if (e.getEntity() instanceof Player) {
                // PvP 规则以受击者所在世界为准（受害者世界的规则应保护受害者）
                World victimWorld = e.getEntity().getWorld();
                if (denied(victimWorld, "deny-pvp")) { cancel(e, victimWorld, "deny-pvp", action("deny-pvp")); return; }
            } else {
                if (denied(w, "deny-attack-mobs")) { cancel(e, w, "deny-attack-mobs", action("deny-attack-mobs")); return; }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent e) {
        if (!enabled()) return;
        Entity victim = e.getEntity();
        World w = victim.getWorld();
        if (victim instanceof Player) {
            if (denied(w, "deny-damage") && !((Player) victim).hasPermission("worldrules.bypass")) {
                e.setCancelled(true);
            }
            if (e.getCause() == EntityDamageEvent.DamageCause.FALL && denied(w, "deny-fall-damage")) {
                e.setCancelled(true);
            }
        } else {
            if (denied(w, "deny-mob-damage")) e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent e) {
        if (!enabled()) return;
        World w = e.getEntity().getWorld();
        if (denied(w, "deny-mob-loot") && !(e.getEntity() instanceof Player)) {
            e.getDrops().clear();
            e.setDroppedExp(0);
        }
        if (denied(w, "deny-xp-drop")) e.setDroppedExp(0);
    }

    // ---- 移动/交互类 ----
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-move")) cancel(e, p.getWorld(), "deny-move", action("deny-move"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSneak(PlayerToggleSneakEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-sneak")) cancel(e, p.getWorld(), "deny-sneak", action("deny-sneak"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSprint(PlayerToggleSprintEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-sprint")) cancel(e, p.getWorld(), "deny-sprint", action("deny-sprint"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-hand-swap")) cancel(e, p.getWorld(), "deny-hand-swap", action("deny-hand-swap"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBedEnter(PlayerBedEnterEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-sleep")) cancel(e, p.getWorld(), "deny-sleep", action("deny-sleep"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-teleport")) cancel(e, p.getWorld(), "deny-teleport", action("deny-teleport"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-portal")) cancel(e, p.getWorld(), "deny-portal", action("deny-portal"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        if (denied(p.getWorld(), "deny-commands")) cancel(e, p.getWorld(), "deny-commands", action("deny-commands"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        // 异步线程不得访问玩家状态：一切判定用同步事件预缓存的上下文
        ChatCtx ctx = chatCache.get(p.getUniqueId());
        if (ctx == null || ctx.bypass) return;
        Object v = rules.getRules(ctx.world).get("deny-chat");
        boolean deny = v instanceof Boolean ? (Boolean) v : (v != null && Boolean.parseBoolean(String.valueOf(v)));
        if (deny) {
            e.setCancelled(true);
            String msg = ChatColor.translateAlternateColorCodes('&',
                    plugin.getConfig().getString("settings.behavior-control.deny-message", "&c你在该世界无法{action}！")
                            .replace("{action}", action("deny-chat")).replace("{rule}", "deny-chat"));
            final String fm = msg;
            // 消息发送投递回玩家所属区域线程（Folia 合规）
            p.getScheduler().execute(plugin, () -> p.sendMessage(fm), null, 0L);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntitySpawn(EntitySpawnEvent e) {
        if (!enabled()) return;
        World w = e.getEntity().getWorld();
        EntityType t = e.getEntity().getType();
        if (denied(w, "deny-mob-spawning") && (e.getEntity() instanceof Mob)) e.setCancelled(true);
        if (denied(w, "deny-animal-spawning") && (e.getEntity() instanceof Animals)) e.setCancelled(true);
        if (denied(w, "deny-monster-spawning") && (e.getEntity() instanceof Monster)) e.setCancelled(true);
    }

    private static Map<String, String[]> buildInfo() {
        Map<String, String[]> m = new LinkedHashMap<>();
        m.put("deny-block-break", new String[]{"禁止破坏方块", "禁止玩家在该世界破坏任何方块。"});
        m.put("deny-block-place", new String[]{"禁止放置方块", "禁止玩家在该世界放置任何方块。"});
        m.put("deny-interact", new String[]{"禁止交互", "禁止玩家在该世界与方块、实体进行交互。"});
        m.put("deny-interact-block", new String[]{"禁止点击方块", "禁止玩家在该世界点击方块（左键与右键）。"});
        m.put("deny-interact-entity", new String[]{"禁止交互实体", "禁止玩家在该世界点击生物或实体。"});
        m.put("deny-explosions", new String[]{"禁止爆炸", "禁止方块与实体爆炸（含苦力怕、TNT）。"});
        m.put("deny-hanging-break", new String[]{"禁止破坏悬挂物", "禁止破坏画、物品展示框等悬挂实体。"});
        m.put("deny-item-drop", new String[]{"禁止丢弃物品", "禁止玩家在该世界丢弃物品。"});
        m.put("deny-item-pickup", new String[]{"禁止拾取物品", "禁止玩家在该世界拾取地上的物品。"});
        m.put("deny-inventory-open", new String[]{"禁止打开容器", "禁止玩家在该世界打开箱子、末影箱等容器。"});
        m.put("deny-pvp", new String[]{"禁止PvP", "禁止玩家在该世界攻击其他玩家。"});
        m.put("deny-attack-mobs", new String[]{"禁止攻击生物", "禁止玩家在该世界攻击任何生物。"});
        m.put("deny-damage", new String[]{"禁止受到伤害", "玩家在该世界不会受到任何伤害。"});
        m.put("deny-fall-damage", new String[]{"禁止坠落伤害", "玩家在该世界不会受到坠落伤害。"});
        m.put("deny-mob-damage", new String[]{"禁止生物受伤", "禁止该世界的生物受到伤害。"});
        m.put("deny-mob-loot", new String[]{"禁止生物掉落", "生物死亡时不掉落物品与经验。"});
        m.put("deny-xp-drop", new String[]{"禁止经验掉落", "任何实体死亡时不掉落经验球。"});
        m.put("deny-move", new String[]{"禁止移动", "禁止玩家在该世界移动（可用于经营/挂机世界）。"});
        m.put("deny-sneak", new String[]{"禁止潜行", "禁止玩家在该世界切换潜行状态。"});
        m.put("deny-sprint", new String[]{"禁止疾跑", "禁止玩家在该世界切换疾跑状态。"});
        m.put("deny-hand-swap", new String[]{"禁止切换副手", "禁止玩家在该世界切换主手与副手物品。"});
        m.put("deny-sleep", new String[]{"禁止睡觉", "禁止玩家在该世界进入床铺睡觉。"});
        m.put("deny-teleport", new String[]{"禁止传送", "禁止玩家在该世界使用 /tp 等传送。"});
        m.put("deny-portal", new String[]{"禁止传送门", "禁止玩家在该世界使用传送门。"});
        m.put("deny-commands", new String[]{"禁止命令", "禁止玩家在该世界执行任何聊天命令。"});
        m.put("deny-chat", new String[]{"禁止聊天", "禁止玩家在该世界发送聊天消息。"});
        m.put("deny-mob-spawning", new String[]{"禁止生物生成", "禁止该世界自然生成或刷怪笼生成所有生物。"});
        m.put("deny-animal-spawning", new String[]{"禁止动物生成", "禁止该世界自然生成动物。"});
        m.put("deny-monster-spawning", new String[]{"禁止怪物生成", "禁止该世界自然生成怪物。"});
        return m;
    }
}
