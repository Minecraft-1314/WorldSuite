package sh.pcx.worldapi;

import org.bukkit.World;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * Minecraft-1314 / WorldSuite 共享 API —— 由 WorldCore 实现并注册到 Bukkit ServicesManager。
 * 其他模块（WorldRules / WorldPacks / WorldTeleport / 你自写的插件）取用方式：
 *
 * <pre>
 * RegisteredServiceProvider&lt;WorldApi&gt; rsp =
 *     Bukkit.getServicesManager().getRegistration(WorldApi.class);
 * WorldApi api = rsp == null ? null : rsp.getProvider();
 * </pre>
 *
 * 所有方法仅依赖 Bukkit/Paper 自带 API，不依赖任何第三方插件。
 */
public interface WorldApi {

    /** 世界别名 → 真实世界名（内部 API 名，如 server:spawn） */
    String resolveName(String nameOrAlias);

    /** 列出所有已加载世界的真实名字 */
    List<String> listWorlds();

    /** 按名字/别名取世界对象，不存在返回 null */
    World getWorld(String nameOrAlias);

    /** 设置世界别名（别名可与真实名互用，大小写不敏感） */
    void setAlias(String world, String alias);

    /** 移除别名 */
    void removeAlias(String alias);

    /** 全部别名映射快照 */
    Map<String, String> getAliases();

    /** 创建或导入一个世界；environment: normal/nether/the_end；seed 可为 null */
    World createWorld(String name, String environment, Long seed);

    /** 创建/导入世界（可带生成器字符串，为空则用默认） */
    World createWorld(String name, String environment, Long seed, String generator);

    /** 卸载世界（save=true 时先保存）。返回是否成功 */
    boolean unloadWorld(String name, boolean save);

    /** 删除世界文件夹（必须先卸载）。返回是否成功 */
    boolean deleteWorld(String name);

    /** 传送玩家到指定世界出生点 */
    boolean teleportToWorld(Player player, String name);

    /** 主世界（默认世界）的真实名字 */
    String getMainWorldName();

    /** 获取 WorldCore 数据文件夹 */
    File getDataFolder();
}
