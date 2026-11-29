package sh.pcx.worldpacks;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * 进服 / 切世界自动下发资源包；退出清理去重记录；重连按配置清理。
 * 所有开关、延迟与强制重发策略均来自 config.yml。
 */
public class PacksListener implements Listener {

    private final PacksPlugin plugin;

    public PacksListener(PacksPlugin plugin) { this.plugin = plugin; }

    private boolean cfgBool(String path, boolean def) {
        return plugin.getConfig().getBoolean(path, def);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        // 重连清理去重记录：仅在 clear-applied-on-quit=false 时，此项才决定是否重新下发
        if (cfgBool("reapply-on-reconnect", true)) plugin.getPacks().onReconnect(e.getPlayer());
        if (cfgBool("auto-apply-on-join", true)) {
            boolean force = cfgBool("force-reapply", false);
            plugin.getPacks().apply(e.getPlayer(), e.getPlayer().getWorld().getName(), force);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent e) {
        if (!cfgBool("auto-apply-on-world-change", true)) return;
        boolean force = cfgBool("force-reapply", false);
        plugin.getPacks().apply(e.getPlayer(), e.getPlayer().getWorld().getName(), force);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        plugin.getPacks().onQuit(e.getPlayer());
    }
}
