package nation2towny;

import com.palmergames.bukkit.towny.TownySettings;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * NationSystem から Towny へ一度だけ移すためのプラグイン。
 *
 * <p>移行が終わったら<b>サーバーから外す</b>こと。常駐させる意味は無いし、
 * 置いたままだと誤って2回目の import を走らせる余地が残る。
 */
public final class Nation2TownyMain extends JavaPlugin {

    /** Towny 既定の name_check_regex。config で上書きできる。 */
    private static final String DEFAULT_NAME_CHECK = "^[\\p{L}\\*a-zA-Z0-9._\\[\\]-]*$";

    private MigrationPlan lastPlan;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getCommand("n2t").setExecutor(new N2TCommand(this));
        getLogger().info("有効化。移行は /n2t check → /n2t import の順で行う");
    }

    /** 直近の {@code /n2t check} の結果。import はこれが無いと動かない。 */
    public MigrationPlan lastPlan() {
        return this.lastPlan;
    }

    public void lastPlan(MigrationPlan plan) {
        this.lastPlan = plan;
    }

    public SourceDao openDao() throws Exception {
        FileConfiguration c = getConfig();
        String host = c.getString("source.host", "");
        if (host.isBlank()) {
            throw new IllegalStateException("config.yml の source.host が空。接続先を書くこと");
        }
        return new SourceDao(
                host,
                c.getInt("source.port", 3306),
                c.getString("source.database", ""),
                c.getString("source.username", ""),
                c.getString("source.password", ""),
                c.getString("source.table-prefix", "nation_"));
    }

    public NameResolver buildNameResolver() {
        List<Path> files = new ArrayList<>();
        for (String s : getConfig().getStringList("migration.usercache-files")) {
            Path p = Path.of(s);
            files.add(p.isAbsolute() ? p : getServer().getWorldContainer().toPath().resolve(s));
        }
        return new NameResolver(files);
    }

    public Planner.Options buildOptions() {
        FileConfiguration c = getConfig();

        // 上限の計算は Towny 側の設定が正。ここで別の値を持つと check と実物がズレる。
        int ratio = TownySettings.getTownBlockRatio();
        int bonus = c.getInt("migration.bonus-blocks", -1);
        if (bonus < 0) {
            bonus = TownySettings.getNewTownBonusBlocks();
        }

        String regex = c.getString("migration.name-check-regex", DEFAULT_NAME_CHECK);
        Pattern pattern;
        try {
            pattern = Pattern.compile(regex);
        } catch (PatternSyntaxException e) {
            getLogger().warning("name-check-regex が壊れているので既定値を使う: " + e.getMessage());
            pattern = Pattern.compile(DEFAULT_NAME_CHECK);
        }

        return new Planner.Options(
                ratio,
                bonus,
                c.getString("migration.world", "Main"),
                c.getBoolean("migration.merge-colonies-into-parent-nation", true),
                pattern);
    }

    public int minAllianceMembers() {
        return getConfig().getInt("migration.min-alliance-members", 2);
    }

    public boolean dryRun() {
        return getConfig().getBoolean("safety.dry-run", true);
    }

    public boolean refuseIfTownyNotEmpty() {
        return getConfig().getBoolean("safety.refuse-if-towny-not-empty", true);
    }
}
