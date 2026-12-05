package sh.pcx.worldisolation;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * 世界隔离监听器：监听进服 / 跨世界移动 / 退出，驱动数据组切换。
 * Folia：这些事件均在该玩家所属区域线程触发，直接读写玩家状态安全。
 * 数据切换本身（capture/apply）必须在同一线程，落盘由 PlayerDataStore 异步调度。
 */
public final class IsolationListener implements Listener {

    private final IsolationPlugin plugin;
    private final IsolationConfig config;
    private final PlayerDataStore store;

    public IsolationListener(IsolationPlugin plugin, IsolationConfig config, PlayerDataStore store) {
        this.plugin = plugin;
        this.config = config;
        this.store = store;
    }

    /** 玩家当前所在世界对应的组（含命名空间/别名兜底） */
    private String groupOf(Player p) {
        return config.groupOf(p.getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        if (!config.enabled()) return;
        Player p = e.getPlayer();
        if (config.bypass(p)) return;
        final String group = groupOf(p);
        long delay = config.applyDelayTicks();
        Runnable task = () -> {
            if (!p.isOnline()) return;
            // 竞态兜底：延迟期间玩家可能已被传送到其他组，此时按当前世界重新核对，
            // 若组已变化则走切组流程，避免用旧组数据覆盖玩家当前状态。
            String current = groupOf(p);
            if (current == null || !current.equalsIgnoreCase(group)) {
                String active = store.activeGroup(p.getUniqueId());
                String from = active != null ? active : group;
                store.switchGroup(p, from, current == null ? group : current);
                if (config.debug()) {
                    plugin.getLogger().info("玩家 " + p.getName() + " 进服延迟期间切组: " + group + " -> " + current);
                }
                return;
            }
            store.onJoin(p, current);
            if (config.debug()) {
                plugin.getLogger().info("玩家 " + p.getName() + " 进服，加载数据组 " + current);
            }
        };
        if (delay <= 0) task.run();
        else p.getScheduler().runDelayed(plugin, t -> task.run(), () -> { }, delay);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent e) {
        if (!config.enabled()) return;
        Player p = e.getPlayer();
        if (config.bypass(p)) return;
        String from = config.groupOf(e.getFrom());
        String to = groupOf(p);
        if (from.equalsIgnoreCase(to)) return; // 同组（主世界/下界/末地互通）不切换
        store.switchGroup(p, from, to);
        p.sendMessage(config.messageGroup("switched", "&a已切换到隔离组 &e{group}", to));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        if (!config.enabled()) return;
        Player p = e.getPlayer();
        if (config.bypass(p)) return;
        store.onQuit(p);
    }

    /**
     * 传送前确保 from 组数据是最新的：PlayerChangedWorldEvent 在移动后触发，
     * 这里在 MONITOR 之前捕获一次"传送前"状态，避免跨组传送时旧组数据已被新操作污染。
     * 采用 LOWEST + 只记录组名（不做捕获），真正的捕获在 change world 中完成。
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onTeleport(PlayerTeleportEvent e) {
        if (!config.enabled()) return;
        // 仅用于确保跨世界传送的 from 组被记录；实际切换在 PlayerChangedWorldEvent 中处理。
        Player p = e.getPlayer();
        if (config.bypass(p)) return;
        if (e.getFrom() == null || e.getTo() == null) return;
        World from = e.getFrom().getWorld();
        World to = e.getTo().getWorld();
        if (from == null || to == null || from.equals(to)) return;
        String fromGroup = config.groupOf(from);
        String toGroup = config.groupOf(to);
        if (fromGroup.equalsIgnoreCase(toGroup)) return;
        if (store.activeGroup(p.getUniqueId()) == null) {
            store.setActiveGroup(p.getUniqueId(), fromGroup);
        }
    }
}
