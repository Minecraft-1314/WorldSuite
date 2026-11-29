package sh.pcx.worldpacks;

import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import sh.pcx.worldapi.WorldApi;

/** WorldPacks —— 每世界资源包（仅外部 HTTP/HTTPS 链接，全项可配置） */
public class PacksPlugin extends JavaPlugin {

    private PackManager packs;
    private WorldApi api;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        // 把 config.yml 传入 PackManager：URL 校验、hash 要求、包数上限、提示、延迟等全部由此读取
        packs = new PackManager(this, getConfig());
        PacksCommand cmd = new PacksCommand(this, packs);
        if (getCommand("worldpacks") != null) getCommand("worldpacks").setExecutor(cmd);
        if (getCommand("wp") != null) getCommand("wp").setExecutor(cmd);
        getServer().getPluginManager().registerEvents(new PacksListener(this), this);
        getServer().getPluginManager().registerEvents(cmd, this);
        RegisteredServiceProvider<WorldApi> rsp = Bukkit.getServicesManager().getRegistration(WorldApi.class);
        api = rsp == null ? null : rsp.getProvider();
        getLogger().info("WorldPacks 已启用 | 已配置世界: " + packs.listConfiguredWorlds().size());
    }

    public PackManager getPacks() { return packs; }
    public WorldApi getApi() { return api; }
}
