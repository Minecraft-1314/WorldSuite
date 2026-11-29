package sh.pcx.worlddatapacks;

import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import sh.pcx.worldapi.WorldApi;

/** WorldDataPacks —— 每世界数据包管理（独立于资源包），配置全由 config.yml 驱动。 */
public class DataPacksPlugin extends JavaPlugin {

    private DatapackManager manager;
    private WorldApi api;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        // 构造函数接收配置：库路径、自动创建、形式过滤等全部读自 config.yml。
        manager = new DatapackManager(this, getConfig());
        DataPacksCommand cmd = new DataPacksCommand(this, manager);
        if (getCommand("worlddatapacks") != null) getCommand("worlddatapacks").setExecutor(cmd);
        if (getCommand("wdp") != null) getCommand("wdp").setExecutor(cmd);
        getServer().getPluginManager().registerEvents(cmd, this);
        RegisteredServiceProvider<WorldApi> rsp = Bukkit.getServicesManager().getRegistration(WorldApi.class);
        api = rsp == null ? null : rsp.getProvider();
        getLogger().info("WorldDataPacks 已启用 | 数据包库: " + manager.getLibrary().getPath());
    }

    public DatapackManager getManager() { return manager; }
    public WorldApi getApi() { return api; }
}
