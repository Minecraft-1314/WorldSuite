package sh.pcx.worldisolation;

import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import sh.pcx.worldapi.WorldApi;

/**
 * WorldIsolation —— 多世界完整隔离（背包 / 末影箱 / 经验 / 游戏模式 / 生命饥饿 / 药水效果）。
 * 隔离粒度为"数据组"：同一组内切换世界（如主世界 / 下界 / 末地）不切换数据，
 * 跨组切换时自动保存旧组、加载新组数据。
 */
public class IsolationPlugin extends JavaPlugin {

    private IsolationConfig config;
    private PlayerDataStore store;
    private IsolationListener listener;
    private IsolationCommand command;
    private WorldApi api;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        config = new IsolationConfig(this);
        store = new PlayerDataStore(this, config);

        listener = new IsolationListener(this, config, store);
        command = new IsolationCommand(this, config, store);

        getServer().getPluginManager().registerEvents(listener, this);
        getServer().getPluginManager().registerEvents(command, this);

        if (getCommand("worldisolation") != null) getCommand("worldisolation").setExecutor(command);
        if (getCommand("wi") != null) getCommand("wi").setExecutor(command);

        RegisteredServiceProvider<WorldApi> rsp = Bukkit.getServicesManager().getRegistration(WorldApi.class);
        api = rsp == null ? null : rsp.getProvider();

        // 启动周期性自动保存
        if (config.enabled()) store.startAutosave();

        getLogger().info("WorldIsolation 已启用 | 总开关=" + config.enabled()
                + " | 数据组=" + config.groupNames());
    }

    @Override
    public void onDisable() {
        try {
            if (store != null) {
                store.stopAutosave();
                store.flushAll(); // 同步落盘，杜绝关服丢数据
            }
        } catch (Exception ex) {
            getLogger().warning("关服落盘异常: " + ex.getMessage());
        }
        getLogger().info("WorldIsolation 已卸载");
    }

    public IsolationConfig getIsolationConfig() { return config; }
    public PlayerDataStore getStore() { return store; }
    public WorldApi getApi() { return api; }
}
