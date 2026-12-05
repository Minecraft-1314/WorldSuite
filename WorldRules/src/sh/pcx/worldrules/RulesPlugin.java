package sh.pcx.worldrules;

import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import sh.pcx.worldapi.WorldApi;

/** WorldRules —— 每世界规则：gamerule/难度/游戏模式/PvP/时间/天气/世界边界/刷怪上限 */
public class RulesPlugin extends JavaPlugin {

    private RuleManager rules;
    private WorldApi api;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        rules = new RuleManager(this);
        RulesCommand cmd = new RulesCommand(this, rules);
        if (getCommand("worldrules") != null) getCommand("worldrules").setExecutor(cmd);
        if (getCommand("wr") != null) getCommand("wr").setExecutor(cmd);
        getServer().getPluginManager().registerEvents(new RulesListener(this), this);
        getServer().getPluginManager().registerEvents(new DimensionListener(this), this);
        getServer().getPluginManager().registerEvents(new BehaviorListener(this, rules), this);
        getServer().getPluginManager().registerEvents(cmd, this);
        RegisteredServiceProvider<WorldApi> rsp = Bukkit.getServicesManager().getRegistration(WorldApi.class);
        api = rsp == null ? null : rsp.getProvider();
        getLogger().info("WorldRules 已启用 | 已配置规则世界: " + rules.listConfiguredWorlds().size());
    }

    public RuleManager getRules() { return rules; }
    public WorldApi getApi() { return api; }
}
