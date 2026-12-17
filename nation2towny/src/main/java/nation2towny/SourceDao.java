package nation2towny;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * NationSystem の MySQL から読む。<b>読むだけで、一切書かない。</b>
 *
 * <p>MySQL ドライバは同梱していない。Paper が {@code libraries/com/mysql/mysql-connector-j}
 * を展開しているので、実行時は DriverManager がそれを拾う。
 */
public final class SourceDao implements AutoCloseable {

    private final Connection conn;
    private final String prefix;

    public SourceDao(String host, int port, String database, String user, String pass, String prefix)
            throws SQLException {
        String url = "jdbc:mysql://" + host + ":" + port + "/" + database
                + "?useUnicode=true&characterEncoding=utf8&useSSL=false&allowPublicKeyRetrieval=true";
        this.conn = DriverManager.getConnection(url, user, pass);
        // 取り違えて書いてしまう事故を潰す。読み取り専用にできない権限でも例外にはしない。
        try {
            this.conn.setReadOnly(true);
        } catch (SQLException ignored) {
            // 読み取り専用にできなくても、このクラスは SELECT しか発行しない
        }
        this.prefix = prefix;
    }

    private String t(String name) {
        return "`" + this.prefix + name + "`";
    }

    public List<Src.Nation> loadNations() throws SQLException {
        String sql = "SELECT id, name, leader_uuid, created_at, level, core_world, core_x, core_y, core_z,"
                + " balance, parent_nation_id FROM " + t("nations") + " ORDER BY id";
        List<Src.Nation> out = new ArrayList<>();
        try (PreparedStatement ps = this.conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                UUID leader = parseUuid(rs.getString("leader_uuid"));
                out.add(new Src.Nation(
                        rs.getInt("id"),
                        rs.getString("name"),
                        leader,
                        rs.getString("created_at"),
                        rs.getInt("level"),
                        rs.getString("core_world"),
                        rs.getInt("core_x"),
                        rs.getInt("core_y"),
                        rs.getInt("core_z"),
                        rs.getDouble("balance"),
                        rs.getInt("parent_nation_id")));
            }
        }
        return out;
    }

    /** nation_id が -1（無所属）の行は返さない。 */
    public List<Src.Citizen> loadCitizens() throws SQLException {
        String sql = "SELECT uuid, nation_id, joined_at FROM " + t("player_stats")
                + " WHERE nation_id <> -1 ORDER BY nation_id, joined_at";
        List<Src.Citizen> out = new ArrayList<>();
        try (PreparedStatement ps = this.conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                UUID u = parseUuid(rs.getString("uuid"));
                if (u == null) {
                    continue;
                }
                out.add(new Src.Citizen(u, rs.getInt("nation_id"), rs.getString("joined_at")));
            }
        }
        return out;
    }

    public List<Src.Chunk> loadTerritory() throws SQLException {
        String sql = "SELECT world, chunk_x, chunk_z, nation_id FROM " + t("territory")
                + " WHERE nation_id IS NOT NULL ORDER BY nation_id, chunk_x, chunk_z";
        List<Src.Chunk> out = new ArrayList<>();
        try (PreparedStatement ps = this.conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new Src.Chunk(
                        rs.getString("world"), rs.getInt("chunk_x"), rs.getInt("chunk_z"), rs.getInt("nation_id")));
            }
        }
        return out;
    }

    /**
     * 同盟。加盟国数が {@code minMembers} 未満のものは返さない。
     *
     * <p>2026-08-13 の実測では 16 件のうち 10 件が加盟1国だけだった。
     * それを Towny の Nation にすると「1町しか居ない国」が並ぶだけなので既定で切る。
     */
    public List<Src.Alliance> loadAlliances(int minMembers) throws SQLException {
        Map<Integer, String> names = new LinkedHashMap<>();
        try (PreparedStatement ps = this.conn.prepareStatement("SELECT id, name FROM " + t("alliances") + " ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                names.put(rs.getInt("id"), rs.getString("name"));
            }
        }
        Map<Integer, List<Integer>> members = new LinkedHashMap<>();
        try (PreparedStatement ps = this.conn.prepareStatement(
                "SELECT alliance_id, nation_id FROM " + t("alliance_members") + " ORDER BY alliance_id, nation_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                members.computeIfAbsent(rs.getInt("alliance_id"), k -> new ArrayList<>()).add(rs.getInt("nation_id"));
            }
        }
        List<Src.Alliance> out = new ArrayList<>();
        for (Map.Entry<Integer, String> e : names.entrySet()) {
            List<Integer> m = members.getOrDefault(e.getKey(), List.of());
            if (m.size() >= minMembers) {
                out.add(new Src.Alliance(e.getKey(), e.getValue(), List.copyOf(m)));
            }
        }
        return out;
    }

    private static UUID parseUuid(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(s.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public void close() {
        try {
            this.conn.close();
        } catch (SQLException ignored) {
            // 閉じられなくてもプロセスの終了で解放される
        }
    }
}
