package nation2towny;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 生データから「Towny に何を作るか」を組み立てる。<b>ここでは一切書き込まない。</b>
 *
 * <p>判定を全部ここに集めてあるので、{@code /n2t check} は Towny を触らずに
 * 実行結果を先に見せられる。書き込みの直前に条件が変わることが無い。
 */
public final class Planner {

    /**
     * @param townBlockRatio Towny の claiming.town_block_ratio と同じ値
     * @param bonusBlocks    claiming.new_town_bonus_claims と同じ値
     * @param world          移行対象のワールド。これ以外の座標は ERROR にする
     */
    public record Options(
            int townBlockRatio,
            int bonusBlocks,
            String world,
            boolean mergeColoniesIntoParentNation,
            Pattern nameCheck
    ) {
    }

    private final NameResolver names;
    private final Options opts;

    public Planner(NameResolver names, Options opts) {
        this.names = names;
        this.opts = opts;
    }

    public MigrationPlan build(
            List<Src.Nation> nations,
            List<Src.Citizen> citizens,
            List<Src.Chunk> chunks,
            List<Src.Alliance> alliances) {

        MigrationPlan plan = new MigrationPlan();

        Map<Integer, List<Src.Citizen>> byNation = new HashMap<>();
        for (Src.Citizen c : citizens) {
            byNation.computeIfAbsent(c.nationId(), k -> new ArrayList<>()).add(c);
        }
        Map<Integer, List<Src.Chunk>> chunksByNation = new HashMap<>();
        for (Src.Chunk c : chunks) {
            chunksByNation.computeIfAbsent(c.nationId(), k -> new ArrayList<>()).add(c);
        }

        // 町名は Towny 側でユニークでなければならない。大文字小文字だけの違いも衝突扱いにする。
        Set<String> usedNames = new HashSet<>();
        // 同じチャンクを2つの町が持っていたら Towny では表現できない。先に来たほうを残す。
        Map<String, Integer> chunkOwner = new HashMap<>();
        Set<UUID> assignedResidents = new HashSet<>();
        Map<Integer, MigrationPlan.PlannedTown> planned = new LinkedHashMap<>();

        for (Src.Nation n : nations) {
            String subject = "国#" + n.id() + " " + n.name();

            if (n.leader() == null) {
                plan.problem(MigrationPlan.Severity.ERROR, subject, "代表の UUID が壊れている");
                continue;
            }
            if (!this.opts.world().equals(n.coreWorld())) {
                plan.problem(MigrationPlan.Severity.ERROR, subject,
                        "コアが対象ワールドの外にある（" + n.coreWorld() + "）");
                continue;
            }

            String name = n.name() == null ? "" : n.name().trim();
            if (name.isEmpty()) {
                plan.problem(MigrationPlan.Severity.ERROR, subject, "国名が空");
                continue;
            }
            if (!this.opts.nameCheck().matcher(name).matches()) {
                plan.problem(MigrationPlan.Severity.ERROR, subject,
                        "町名として使えない文字が入っている（Towny の name_check_regex を広げるか改名が要る）");
                continue;
            }
            if (!usedNames.add(name.toLowerCase(Locale.ROOT))) {
                plan.problem(MigrationPlan.Severity.ERROR, subject, "町名が他と衝突している");
                continue;
            }

            // 住民。町長を必ず先頭に置く。
            List<Src.Citizen> members = byNation.getOrDefault(n.id(), List.of());
            List<MigrationPlan.Resident> residents = new ArrayList<>();
            Optional<String> mayorName = this.names.nameOf(n.leader());
            if (mayorName.isEmpty()) {
                plan.problem(MigrationPlan.Severity.ERROR, subject,
                        "代表の名前を usercache から引けない（UUID " + n.leader() + "）");
                continue;
            }
            residents.add(new MigrationPlan.Resident(n.leader(), mayorName.get()));
            assignedResidents.add(n.leader());

            for (Src.Citizen c : members) {
                if (c.uuid().equals(n.leader())) {
                    continue;
                }
                if (!assignedResidents.add(c.uuid())) {
                    plan.problem(MigrationPlan.Severity.WARN, subject,
                            "既に別の町の住民になっている UUID を飛ばした（" + c.uuid() + "）");
                    continue;
                }
                Optional<String> nm = this.names.nameOf(c.uuid());
                if (nm.isEmpty()) {
                    plan.problem(MigrationPlan.Severity.WARN, subject,
                            "住民の名前を usercache から引けないので飛ばした（" + c.uuid() + "）");
                    continue;
                }
                residents.add(new MigrationPlan.Resident(c.uuid(), nm.get()));
            }

            // 領土。homeblock はコアのあるチャンクにする。
            int coreCx = Math.floorDiv(n.coreX(), 16);
            int coreCz = Math.floorDiv(n.coreZ(), 16);
            List<int[]> claim = new ArrayList<>();
            boolean coreClaimed = false;
            for (Src.Chunk c : chunksByNation.getOrDefault(n.id(), List.of())) {
                if (!this.opts.world().equals(c.world())) {
                    plan.problem(MigrationPlan.Severity.WARN, subject,
                            "対象ワールド外のチャンクを飛ばした（" + c.world() + "）");
                    continue;
                }
                String key = c.chunkX() + ":" + c.chunkZ();
                Integer owner = chunkOwner.putIfAbsent(key, n.id());
                if (owner != null) {
                    plan.problem(MigrationPlan.Severity.WARN, subject,
                            "チャンク " + key + " は国#" + owner + " と重複しているので飛ばした");
                    continue;
                }
                if (c.chunkX() == coreCx && c.chunkZ() == coreCz) {
                    claim.add(0, new int[]{c.chunkX(), c.chunkZ()});
                    coreClaimed = true;
                } else {
                    claim.add(new int[]{c.chunkX(), c.chunkZ()});
                }
            }
            if (claim.isEmpty()) {
                plan.problem(MigrationPlan.Severity.ERROR, subject, "領土が1チャンクも無い");
                continue;
            }
            if (!coreClaimed) {
                // コアのチャンクが領土に入っていない国。homeblock は先頭のチャンクで代用し、
                // spawn だけコア座標に置く。Towny は homeblock が町の領土内であることを要求する。
                plan.problem(MigrationPlan.Severity.WARN, subject,
                        "コアのチャンクが領土に含まれていないので、先頭のチャンクを homeblock にした");
            }

            int quota = this.opts.bonusBlocks() + residents.size() * this.opts.townBlockRatio();
            if (claim.size() > quota) {
                plan.problem(MigrationPlan.Severity.WARN, subject,
                        "claim " + claim.size() + " が上限 " + quota + " を超えている（超過 "
                                + (claim.size() - quota) + "）。移行はするが、以後 claim できない");
            }

            MigrationPlan.PlannedTown t = new MigrationPlan.PlannedTown(
                    n.id(), n.name(), name, n.leader(), List.copyOf(residents), List.copyOf(claim),
                    this.opts.world(), n.coreX(), n.coreY(), n.coreZ(),
                    n.balance(), this.opts.bonusBlocks(), n.level());
            planned.put(n.id(), t);
            plan.addTown(t);
        }

        buildNations(plan, planned, nations, alliances);
        return plan;
    }

    /** 同盟を Towny の Nation にする。属領はオプション次第で宗主と同じ Nation に入れる。 */
    private void buildNations(
            MigrationPlan plan,
            Map<Integer, MigrationPlan.PlannedTown> planned,
            List<Src.Nation> nations,
            List<Src.Alliance> alliances) {

        Set<String> usedNames = new HashSet<>();
        Set<Integer> alreadyInNation = new HashSet<>();

        for (Src.Alliance a : alliances) {
            String subject = "同盟#" + a.id() + " " + a.name();
            String name = a.name() == null ? "" : a.name().trim();
            if (name.isEmpty() || !this.opts.nameCheck().matcher(name).matches()) {
                plan.problem(MigrationPlan.Severity.WARN, subject, "国名として使えないので Nation を作らなかった");
                continue;
            }
            if (!usedNames.add(name.toLowerCase(Locale.ROOT))) {
                plan.problem(MigrationPlan.Severity.WARN, subject, "国名が衝突しているので飛ばした");
                continue;
            }
            List<Integer> members = new ArrayList<>();
            for (int nid : a.memberNationIds()) {
                if (!planned.containsKey(nid)) {
                    plan.problem(MigrationPlan.Severity.WARN, subject, "町にならなかった国#" + nid + " を除外した");
                    continue;
                }
                if (!alreadyInNation.add(nid)) {
                    plan.problem(MigrationPlan.Severity.WARN, subject,
                            "国#" + nid + " は既に別の Nation に入っているので除外した");
                    continue;
                }
                members.add(nid);
            }
            if (members.size() < 2) {
                plan.problem(MigrationPlan.Severity.WARN, subject, "加盟が2町未満になったので Nation を作らなかった");
                members.forEach(alreadyInNation::remove);
                continue;
            }
            plan.addNation(new MigrationPlan.PlannedNation(name, members.get(0), List.copyOf(members)));
        }

        if (!this.opts.mergeColoniesIntoParentNation()) {
            return;
        }
        // 属領を宗主と同じ Nation にまとめる。Towny に宗主・属領の上下関係は無いので対等になる。
        for (Src.Nation n : nations) {
            if (!n.isColony() || !planned.containsKey(n.id()) || !planned.containsKey(n.parentId())) {
                continue;
            }
            if (alreadyInNation.contains(n.id()) || alreadyInNation.contains(n.parentId())) {
                plan.problem(MigrationPlan.Severity.WARN, "属領 " + n.name(),
                        "宗主か属領が既に別の Nation に入っているので、まとめなかった");
                continue;
            }
            MigrationPlan.PlannedTown parent = planned.get(n.parentId());
            String name = parent.name();
            if (!usedNames.add(name.toLowerCase(Locale.ROOT))) {
                plan.problem(MigrationPlan.Severity.WARN, "属領 " + n.name(),
                        "宗主名と同じ Nation 名が既にあるので、まとめなかった");
                continue;
            }
            alreadyInNation.add(n.id());
            alreadyInNation.add(n.parentId());
            plan.addNation(new MigrationPlan.PlannedNation(name, n.parentId(), List.of(n.parentId(), n.id())));
            plan.problem(MigrationPlan.Severity.INFO, "属領 " + n.name(),
                    "宗主 " + parent.name() + " と同じ Nation にまとめた（首都は宗主）");
        }
    }
}
