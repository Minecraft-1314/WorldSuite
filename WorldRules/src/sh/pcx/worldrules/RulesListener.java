package sh.pcx.worldrules;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 进服 / 切世界时按全局配置应用该世界规则 */
public class RulesListener implements Listener {

    private final RulesPlugin plugin;

    public RulesListener(RulesPlugin plugin) { this.plugin = plugin; }

    private FileConfiguration cfg() { return plugin.getConfig(); }

    private boolean flag(String key, boolean def) { return cfg().getBoolean("settings." + key, def); }

    private Set<String> skipWorlds() {
        Set<String> s = new HashSet<>();
        List<String> list = cfg().getStringList("settings.skip-worlds");
        for (String w : list) if (w != null && !w.trim().isEmpty()) s.add(w.trim());
        return s;
    }

    /** 按配置决定是否应用；delay 用于进服/切世界时延后执行 */
    private void tryApply(Player p, boolean join) {
        String onKey = join ? "apply-on-join" : "apply-on-world-change";
        if (!flag(onKey, true)) return;
        World w = p.getWorld();
        if (w == null) return;
        String name = w.getName();
        if (skipWorlds().contains(name)) return;
        if (flag("only-configured-worlds", true) && !plugin.getRules().listConfiguredWorlds().contains(name)) return;
        long delay = Math.max(0L, cfg().getLong("settings.apply-delay-ticks", 1L));
        boolean gm = flag("apply-gamemode", true);
        boolean debug = flag("debug-logging", false);

        Runnable task = () -> {
            if (!p.isOnline()) return;
            // 延迟期间玩家可能已切到别的世界：复查，避免把旧世界规则应用到新世界
            World now = p.getWorld();
            if (now == null || !now.getName().equals(name)) return;
            plugin.getRules().apply(p, now, gm);
            if (debug) plugin.getLogger().info("已对玩家 " + p.getName() + " 应用世界 " + name + " 的规则");
            if (flag("notify-player", false)) {
                String msg = cfg().getString("settings.notify-player-message", "&a已进入世界 &f{world}&a，规则已应用")
                        .replace("{world}", name);
                p.sendMessage(LegacyComponentSerializer.legacyAmpersand().deserialize(msg));
            }
        };
        if (delay <= 0L) task.run();
        else Bukkit.getGlobalRegionScheduler().runDelayed(plugin, t -> task.run(), delay);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) { tryApply(e.getPlayer(), true); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent e) { tryApply(e.getPlayer(), false); }
}
