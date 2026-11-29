package sh.pcx.worldrules;

import org.bukkit.ChatColor;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.List;

/**
 * 维度进入控制：阻止玩家进入被禁维度/世界。
 * 违规仅取消进入并发送提示，不强制传送（config: dimension-control）。
 * Folia：事件均在 region/玩家线程触发，直接读写事件对象即可，无共享可变状态。
 */
public class DimensionListener implements Listener {
    private final RulesPlugin plugin;

    public DimensionListener(RulesPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("dimension-control.enabled", false);
    }

    /** 玩家是否可绕过（权限或玩家名白名单） */
    private boolean bypass(Player p) {
        String perm = plugin.getConfig().getString("dimension-control.bypass-permission", "worldrules.dimension.bypass");
        if (perm != null && !perm.isEmpty() && p.hasPermission(perm)) return true;
        for (String s : plugin.getConfig().getStringList("dimension-control.player-whitelist")) {
            if (s.equalsIgnoreCase(p.getName())) return true;
        }
        return false;
    }

    /** 某世界是否处于被禁状态（例外白名单优先） */
    private boolean isBlocked(World w, ConfigurationSection c) {
        if (w == null) return false;
        String name = w.getName();
        for (String s : c.getStringList("allowed-worlds")) if (s.equalsIgnoreCase(name)) return false;
        for (String s : c.getStringList("blocked-worlds")) if (s.equalsIgnoreCase(name)) return true;
        String env = w.getEnvironment().name();
        for (String s : c.getStringList("blocked-environments")) if (s.equalsIgnoreCase(env)) return true;
        return false;
    }

    /** 传送原因是否属于需要检查的范围；check-causes 为空表示全部检查 */
    private boolean causeChecked(PlayerTeleportEvent.TeleportCause cause) {
        List<String> causes = plugin.getConfig().getStringList("dimension-control.check-causes");
        if (causes.isEmpty()) return true;
        if (cause == null) return true;
        for (String s : causes) if (s.equalsIgnoreCase(cause.name())) return true;
        return false;
    }

    /** 返回给玩家的阻止提示；null 表示允许进入 */
    private String denyMessage(Player p, World target) {
        if (!enabled() || target == null) return null;
        if (bypass(p)) return null;
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("dimension-control");
        if (c == null) return null;
        // 例外世界优先放行
        for (String s : c.getStringList("allowed-worlds")) {
            if (s.equalsIgnoreCase(target.getName())) return null;
        }
        // 玩家已在被禁维度内时不再拦截，避免其在该维度内部传送/使用闸门时被卡死
        if (isBlocked(p.getWorld(), c)) return null;
        if (!isBlocked(target, c)) return null;
        String msg = c.getString("deny-message", "&c你无权进入 &e{world} &c（{env} 维度）");
        if (msg == null || msg.isEmpty()) msg = "&c你无权进入 &e{world} &c（{env} 维度）";
        msg = msg.replace("{world}", target.getName())
                 .replace("{env}", target.getEnvironment().name());
        return ChatColor.translateAlternateColorCodes('&', msg);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        if (!causeChecked(e.getCause())) return;
        String deny = denyMessage(e.getPlayer(), e.getTo() == null ? null : e.getTo().getWorld());
        if (deny != null) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(deny);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent e) {
        if (!causeChecked(e.getCause())) return;
        String deny = denyMessage(e.getPlayer(), e.getTo() == null ? null : e.getTo().getWorld());
        if (deny != null) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(deny);
        }
    }

    /** 登录时若已在被禁维度，仅发提示（不强制传送） */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        if (!enabled()) return;
        Player p = e.getPlayer();
        if (bypass(p)) return;
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("dimension-control");
        if (c == null || !c.getBoolean("notify-on-join", true)) return;
        World w = p.getWorld();
        if (!isBlocked(w, c)) return;
        String msg = c.getString("join-message", "&e你当前处于受限维度 &f{world}&e，请联系管理员");
        if (msg == null || msg.isEmpty()) msg = "&e你当前处于受限维度 &f{world}&e，请联系管理员";
        msg = msg.replace("{world}", w.getName()).replace("{env}", w.getEnvironment().name());
        p.sendMessage(ChatColor.translateAlternateColorCodes('&', msg));
    }
}
