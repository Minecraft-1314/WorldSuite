package sh.pcx.worldcore;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import sh.pcx.worldapi.WorldApi;

/** WorldCore —— 世界核心：创建/导入/加载/卸载/删除/别名，暴露 WorldApi 供其它模块使用 */
public class WorldCorePlugin extends JavaPlugin {

    private WorldManager manager;
    private CoreCommand command;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        manager = new WorldManager(this);
        ConfigHelper cfg = manager.config();
        command = new CoreCommand(this, manager);

        // 注册共享 API（松耦合，其它插件经 ServicesManager 获取，无需硬依赖）
        Bukkit.getServicesManager().register(WorldApi.class, manager, this, ServicePriority.Normal);

        if (getCommand("worldcore") != null) getCommand("worldcore").setExecutor(command);
        if (getCommand("wc") != null) getCommand("wc").setExecutor(command);
        getServer().getPluginManager().registerEvents(command, this);

        // settings.auto-load-on-startup + settings.startup-worlds：启动时自动加载指定世界
        if (cfg.getBoolean("settings.auto-load-on-startup", true)) {
            for (String name : cfg.getStringList("settings.startup-worlds")) {
                if (name == null || name.trim().isEmpty()) continue;
                final String worldName = name.trim();
                // Folia：跨世界加载必须在全局区域调度器上执行
                Bukkit.getGlobalRegionScheduler().execute(this, () -> {
                    if (manager.getWorld(worldName) != null) return;
                    if (!cfg.isWorldAllowed(worldName)) {
                        cfg.debug("启动加载跳过被禁止的世界: " + worldName);
                        return;
                    }
                    World w = new WorldCreator(worldName).createWorld();
                    cfg.debug((w == null ? "启动加载失败: " : "启动已加载: ") + worldName);
                });
            }
        }
        cfg.debug("WorldCore 启用 | 主世界=" + manager.getMainWorldName()
                + " | 已加载世界=" + manager.listWorlds().size()
                + " | 别名=" + manager.getAliases().size());
        getLogger().info("WorldCore 已启用 | 已加载世界: " + manager.listWorlds().size()
                + " | 别名: " + manager.getAliases().size());
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            Bukkit.getServicesManager().unregister(manager);
            manager.saveAliases();
        }
        getLogger().info("WorldCore 已卸载");
    }

    public WorldManager getManager() { return manager; }
}
