package nation2towny;

import java.util.List;
import java.util.UUID;

/**
 * NationSystem 側から読み出した生データ。
 *
 * <p>ここに置いてあるものは <b>NationSystem の語彙のまま</b>で、Towny の語彙には直さない。
 * 変換は {@link Planner} が一手に引き受ける。読み出しと変換を混ぜると、
 * 「DB がこうだったのか、変換でこうなったのか」が後から切り分けられなくなる。
 */
public final class Src {

    private Src() {
    }

    /**
     * 国。Towny では Town（町）になる。
     *
     * @param level     NationSystem のレベル 1〜10。Towny には保存先が無いので参考情報としてだけ持つ
     * @param parentId  宗主国の id。属領でなければ -1
     */
    public record Nation(
            int id,
            String name,
            UUID leader,
            String createdAt,
            int level,
            String coreWorld,
            int coreX,
            int coreY,
            int coreZ,
            double balance,
            int parentId
    ) {
        public boolean isColony() {
            return this.parentId != -1;
        }
    }

    /** 国民。nationId は必ず実在する国を指す（孤児が無いことは移行前に確認済み）。 */
    public record Citizen(UUID uuid, int nationId, String joinedAt) {
    }

    /** 領土1チャンク。チャンク座標であってブロック座標ではない。 */
    public record Chunk(String world, int chunkX, int chunkZ, int nationId) {
    }

    /** 同盟。Towny では Nation（国）になる。 */
    public record Alliance(int id, String name, List<Integer> memberNationIds) {
    }
}
