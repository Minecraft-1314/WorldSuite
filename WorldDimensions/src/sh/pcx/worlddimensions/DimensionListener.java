package sh.pcx.worlddimensions;

import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * 维度进入拦截：玩家尝试进入已关闭的世界时，仅取消进入并发送提示。
 * 不传送、不踢出、不改动已在目标世界内的玩家。
 * Folia：事件在玩家所在区域线程触发，直接读写事件对象即可，无共享可变状态。
 */
public class DimensionListener implements Listener {

    private final DimensionManager manager;

    public DimensionListener(DimensionsPlugin plugin, DimensionManager manager) {
        this.manager = manager;
    }

    /** 返回拒绝理由（已翻译好的提示）；null 表示允许 */
    private String denyMessage(Player p, World target, org.bukkit.event.player.PlayerTeleportEvent.TeleportCause cause) {
        if (!manager.isEnabled() || target == null || p == null) return null;
        if (!manager.causeChecked(cause)) return null;
        if (manager.bypass(p)) return null;
        String name = target.getName();
        if (manager.isOpen(name)) return null;
        return manager.message("deny",
                "&c世界 &e{world} &c（{env} 维度）当前已关闭，无法进入",
                name, manager.envName(target));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        String deny = denyMessage(e.getPlayer(),
                e.getTo() == null ? null : e.getTo().getWorld(), e.getCause());
        if (deny != null) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(deny);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent e) {
        String deny = denyMessage(e.getPlayer(),
                e.getTo() == null ? null : e.getTo().getWorld(), e.getCause());
        if (deny != null) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(deny);
        }
    }
}
