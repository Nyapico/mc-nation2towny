package nation2towny;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.TownyUniverse;
import com.palmergames.bukkit.towny.db.TownyDataSource;
import com.palmergames.bukkit.towny.object.Nation;
import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;
import com.palmergames.bukkit.towny.object.TownBlock;
import com.palmergames.bukkit.towny.object.TownyWorld;
import com.palmergames.bukkit.towny.object.economy.BankAccount;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * {@link MigrationPlan} を Towny に書く。<b>判断はしない。</b>
 *
 * <p>Towny のデータファイルを外から組み立てるのではなく API を通すのは、
 * UUID の索引・保存・整合を Towny 自身に任せるため。バージョンが上がっても壊れにくい。
 *
 * <p>途中で失敗した町があっても他の町は続ける。全部やり直すより、
 * 失敗した町だけを後から手当てするほうが実際には早い。失敗は {@link Result#failures()} に残る。
 */
public final class TownyWriter {

    public record Result(
            int towns,
            int residents,
            int townBlocks,
            int nations,
            List<String> failures
    ) {
        public boolean ok() {
            return this.failures.isEmpty();
        }
    }

    private final Logger log;
    private final boolean dryRun;

    public TownyWriter(Logger log, boolean dryRun) {
        this.log = log;
        this.dryRun = dryRun;
    }

    public Result apply(MigrationPlan plan) {
        TownyUniverse tu = TownyUniverse.getInstance();
        TownyDataSource ds = tu.getDataSource();
        List<String> failures = new ArrayList<>();

        int townCount = 0;
        int residentCount = 0;
        int blockCount = 0;
        Map<Integer, Town> bySourceId = new HashMap<>();

        for (MigrationPlan.PlannedTown pt : plan.towns()) {
            if (this.dryRun) {
                this.log.info("[dry-run] 町 " + pt.name() + " 住民" + pt.residents().size()
                        + " チャンク" + pt.chunks().size());
                townCount++;
                residentCount += pt.residents().size();
                blockCount += pt.chunks().size();
                continue;
            }
            try {
                Town town = createTown(tu, ds, pt);
                bySourceId.put(pt.sourceId(), town);
                townCount++;
                residentCount += pt.residents().size();
                blockCount += pt.chunks().size();
            } catch (Exception e) {
                String msg = "町 " + pt.name() + " の作成に失敗: " + e.getClass().getSimpleName() + " " + e.getMessage();
                this.log.warning(msg);
                failures.add(msg);
            }
        }

        int nationCount = 0;
        for (MigrationPlan.PlannedNation pn : plan.nations()) {
            if (this.dryRun) {
                this.log.info("[dry-run] 国 " + pn.name() + " 加盟" + pn.memberSourceIds().size());
                nationCount++;
                continue;
            }
            try {
                createNation(tu, ds, pn, bySourceId);
                nationCount++;
            } catch (Exception e) {
                String msg = "国 " + pn.name() + " の作成に失敗: " + e.getClass().getSimpleName() + " " + e.getMessage();
                this.log.warning(msg);
                failures.add(msg);
            }
        }

        if (!this.dryRun) {
            ds.saveAll();
        }
        return new Result(townCount, residentCount, blockCount, nationCount, List.copyOf(failures));
    }

    private Town createTown(TownyUniverse tu, TownyDataSource ds, MigrationPlan.PlannedTown pt) throws Exception {
        tu.newTown(pt.name());
        Town town = tu.getTown(pt.name());
        if (town == null) {
            throw new IllegalStateException("newTown の直後に町を引けない");
        }

        // 住民。先頭が町長。既に居る Resident は作り直さずに使う（統合版が別サーバーで
        // 先に登録されている場合がある）。
        Resident mayor = null;
        for (MigrationPlan.Resident r : pt.residents()) {
            Resident res = tu.getResident(r.uuid());
            if (res == null) {
                res = ds.newResident(r.name(), r.uuid());
            }
            if (res.hasTown()) {
                // Planner が弾いているはずだが、Towny 側に先客が居ることもある
                this.log.warning("住民 " + r.name() + " は既に町に所属しているので飛ばした");
                continue;
            }
            res.setTown(town);
            ds.saveResident(res);
            if (mayor == null) {
                mayor = res;
            }
        }
        if (mayor == null) {
            throw new IllegalStateException("住民を1人も入れられなかった");
        }
        town.setMayor(mayor);

        // 領土。先頭が homeblock になる。
        TownyWorld world = tu.getWorld(pt.world());
        if (world == null) {
            throw new IllegalStateException("Towny が知らないワールド: " + pt.world());
        }
        TownBlock home = null;
        for (int[] c : pt.chunks()) {
            TownBlock tb = new TownBlock(c[0], c[1], world);
            tb.setTown(town);
            // setTown が町側にも登録するかは版によって差があるので、入っていなければ足す。
            if (!town.hasTownBlock(tb)) {
                town.addTownBlock(tb);
            }
            tu.addTownBlock(tb);
            ds.saveTownBlock(tb);
            if (home == null) {
                home = tb;
            }
        }
        if (home != null) {
            town.forceSetHomeBlock(home);
        }

        World bukkitWorld = Bukkit.getWorld(pt.world());
        if (bukkitWorld != null) {
            town.setSpawn(new Location(bukkitWorld, pt.spawnX() + 0.5, pt.spawnY() + 1, pt.spawnZ() + 0.5));
        } else {
            this.log.warning("ワールド " + pt.world() + " が読み込まれていないので spawn を設定できなかった: " + pt.name());
        }

        // 10 + 住民数×ratio の「10」の部分。claim 上限そのものは Towny が計算する。
        town.setBonusBlocks(pt.bonusBlocks());

        if (pt.balance() > 0) {
            // 経済（Vault）が入っていないと BankAccount の操作は失敗する。
            // 国庫が移せなくても町そのものは成立するので、落とさず警告に留める。
            try {
                BankAccount acc = town.getAccount();
                if (acc != null) {
                    acc.setBalance(pt.balance(), "nation2towny migration");
                }
            } catch (Exception e) {
                this.log.warning("国庫を移せなかった（経済が無いか失敗）: " + pt.name() + " — " + e.getMessage());
            }
        }

        ds.saveTown(town);
        return town;
    }

    private void createNation(
            TownyUniverse tu, TownyDataSource ds,
            MigrationPlan.PlannedNation pn, Map<Integer, Town> bySourceId) throws Exception {

        ds.newNation(pn.name());
        Nation nation = tu.getNation(pn.name());
        if (nation == null) {
            throw new IllegalStateException("newNation の直後に国を引けない");
        }
        for (int sourceId : pn.memberSourceIds()) {
            Town town = bySourceId.get(sourceId);
            if (town == null) {
                this.log.warning("国 " + pn.name() + ": 町#" + sourceId + " が作られていないので加盟させない");
                continue;
            }
            town.setNation(nation);
            if (!nation.hasTown(town)) {
                nation.addTown(town);
            }
            ds.saveTown(town);
        }
        Town capital = bySourceId.get(pn.capitalSourceId());
        if (capital != null) {
            nation.forceSetCapital(capital);
            Resident king = capital.getMayor();
            if (king != null) {
                nation.setKing(king);
            }
        }
        ds.saveNation(nation);
    }

    /** 移行先が空かどうか。空でない Towny に流し込むと元の町と混ざって切り分けられなくなる。 */
    public static boolean townyIsEmpty() {
        return TownyAPI.getInstance().getTowns().isEmpty()
                && TownyAPI.getInstance().getNations().isEmpty();
    }
}
