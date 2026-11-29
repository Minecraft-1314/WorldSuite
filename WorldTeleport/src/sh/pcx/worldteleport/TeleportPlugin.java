package sh.pcx.worldteleport;

import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import sh.pcx.worldapi.WorldApi;

/** WorldTeleport —— 传送：世界出生点 / 世界坐标 / 个人重生点。兼容菜单 command: 调用 */
public class TeleportPlugin extends JavaPlugin {

    private TeleportManager manager;
    private WorldApi api;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        manager = new TeleportManager(this);
        TeleportCommand cmd = new TeleportCommand(this, manager);
        if (getCommand("worldteleport") != null) getCommand("worldteleport").setExecutor(cmd);
        if (getCommand("wt") != null) getCommand("wt").setExecutor(cmd);
        getServer().getPluginManager().registerEvents(cmd, this);
        RegisteredServiceProvider<WorldApi> rsp = Bukkit.getServicesManager().getRegistration(WorldApi.class);
        api = rsp == null ? null : rsp.getProvider();
        getLogger().info("WorldTeleport 已启用 | 命令 /wt 可用于菜单 command: 调用");
    }

    public TeleportManager getManager() { return manager; }
    public WorldApi getApi() { return api; }
}
