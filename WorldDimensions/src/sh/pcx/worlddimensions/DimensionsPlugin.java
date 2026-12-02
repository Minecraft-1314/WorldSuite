package sh.pcx.worlddimensions;

import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import sh.pcx.worldapi.WorldApi;

/** WorldDimensions —— 按世界名开关维度进入权限（主世界/下界/末地/自定义），仅阻止进入 */
public class DimensionsPlugin extends JavaPlugin {

    private DimensionManager manager;
    private WorldApi api;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        manager = new DimensionManager(this);
        DimensionsCommand cmd = new DimensionsCommand(this, manager);
        if (getCommand("worlddimensions") != null) getCommand("worlddimensions").setExecutor(cmd);
        if (getCommand("wdim") != null) getCommand("wdim").setExecutor(cmd);
        getServer().getPluginManager().registerEvents(new DimensionListener(this, manager), this);
        getServer().getPluginManager().registerEvents(cmd, this);
        RegisteredServiceProvider<WorldApi> rsp = Bukkit.getServicesManager().getRegistration(WorldApi.class);
        api = rsp == null ? null : rsp.getProvider();
        getLogger().info("WorldDimensions 已启用 | 总开关=" + manager.isEnabled());
    }

    public DimensionManager getManager() { return manager; }
    public WorldApi getApi() { return api; }
}
