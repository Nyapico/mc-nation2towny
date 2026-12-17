package nation2towny;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 「Towny に何を作るか」を確定させたもの。<b>ここに来た時点で判断は全部終わっている。</b>
 *
 * <p>{@link TownyWriter} はこの中身をそのまま書くだけで、条件分岐や差し替えをしない。
 * そうしておけば {@code /n2t check} で出した内容と実際に書かれるものが必ず一致する。
 */
public final class MigrationPlan {

    /** 深刻度。ERROR が1件でもあれば import は実行しない。 */
    public enum Severity { ERROR, WARN, INFO }

    /**
     * @param subject 対象の名前（町名・プレイヤー名など）。一覧で人が読む用
     */
    public record Problem(Severity severity, String subject, String message) {
        @Override
        public String toString() {
            return "[" + this.severity + "] " + this.subject + " — " + this.message;
        }
    }

    /**
     * 作る町ひとつぶん。
     *
     * @param sourceName  NationSystem 側の元の国名。改名した場合に照合するため残す
     * @param name        Towny に登録する町名
     * @param residents   住民。<b>先頭が町長</b>
     * @param chunks      claim するチャンク。<b>先頭が homeblock（＝コアの位置）</b>
     * @param bonusBlocks 10 + 住民数×ratio の「10」の部分
     */
    public record PlannedTown(
            int sourceId,
            String sourceName,
            String name,
            UUID mayor,
            List<Resident> residents,
            List<int[]> chunks,
            String world,
            int spawnX,
            int spawnY,
            int spawnZ,
            double balance,
            int bonusBlocks,
            int sourceLevel
    ) {
    }

    /** Towny の Resident 1人。名前は usercache から引いたもの。 */
    public record Resident(UUID uuid, String name) {
    }

    /**
     * 作る国ひとつぶん（NationSystem の同盟が元）。
     *
     * @param capitalSourceId 首都にする町の NationSystem 側 id
     */
    public record PlannedNation(String name, int capitalSourceId, List<Integer> memberSourceIds) {
    }

    private final List<PlannedTown> towns = new ArrayList<>();
    private final List<PlannedNation> nations = new ArrayList<>();
    private final List<Problem> problems = new ArrayList<>();

    void addTown(PlannedTown t) {
        this.towns.add(t);
    }

    void addNation(PlannedNation n) {
        this.nations.add(n);
    }

    void problem(Severity s, String subject, String message) {
        this.problems.add(new Problem(s, subject, message));
    }

    public List<PlannedTown> towns() {
        return List.copyOf(this.towns);
    }

    public List<PlannedNation> nations() {
        return List.copyOf(this.nations);
    }

    public List<Problem> problems() {
        return List.copyOf(this.problems);
    }

    public boolean hasErrors() {
        return this.problems.stream().anyMatch(p -> p.severity() == Severity.ERROR);
    }

    public int totalResidents() {
        return this.towns.stream().mapToInt(t -> t.residents().size()).sum();
    }

    public int totalChunks() {
        return this.towns.stream().mapToInt(t -> t.chunks().size()).sum();
    }

    /**
     * 人が読む要約。
     *
     * @param maxProblemLines 問題を何行まで出すか。0 以下なら全部
     */
    public String renderReport(int maxProblemLines) {
        StringBuilder sb = new StringBuilder();
        sb.append("町 ").append(this.towns.size())
                .append(" / 住民 ").append(totalResidents())
                .append(" / チャンク ").append(totalChunks())
                .append(" / 国 ").append(this.nations.size()).append('\n');

        long err = this.problems.stream().filter(p -> p.severity() == Severity.ERROR).count();
        long warn = this.problems.stream().filter(p -> p.severity() == Severity.WARN).count();
        sb.append("ERROR ").append(err).append(" / WARN ").append(warn).append('\n');

        int shown = 0;
        for (Problem p : this.problems) {
            if (p.severity() == Severity.INFO) {
                continue;
            }
            if (maxProblemLines > 0 && shown >= maxProblemLines) {
                sb.append("  … 残り ").append(this.problems.size() - shown).append(" 件は /n2t report で\n");
                break;
            }
            sb.append("  ").append(p).append('\n');
            shown++;
        }
        return sb.toString();
    }
}
