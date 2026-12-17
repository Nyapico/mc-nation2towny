package nation2towny;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * UUID からプレイヤー名を引く。
 *
 * <p>Towny の Resident は名前と UUID の両方を要求するが、NationSystem は UUID しか持っていない。
 * <b>統合版（Floodgate）のプレイヤーは Mojang の API では引けない</b>ので、
 * サーバーの {@code usercache.json} が唯一の手段になる。
 * 2026-08-13 の実測では国民 413 人のうち 121 人が統合版で、全員 usercache から引けた。
 *
 * <p>usercache は起動中に上書きされ、古いエントリは押し出される。
 * 移行時は<b>停止中にコピーしたものを使う</b>こと。
 */
public final class NameResolver {

    private final Map<UUID, String> names = new HashMap<>();

    /**
     * @param usercacheFiles 読む順に渡す。同じ UUID があれば<b>先に読んだほうを優先</b>する
     */
    public NameResolver(List<Path> usercacheFiles) {
        for (Path p : usercacheFiles) {
            load(p);
        }
    }

    private void load(Path path) {
        if (!Files.isReadable(path)) {
            return;
        }
        String json;
        try (BufferedReader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[8192];
            int n;
            while ((n = r.read(buf)) > 0) {
                sb.append(buf, 0, n);
            }
            json = sb.toString();
        } catch (Exception e) {
            return;
        }
        // usercache.json は [{"name":"...","uuid":"...","expiresOn":"..."}, ...] の単純な形。
        // ここのためだけに JSON ライブラリを足すのは重いので、素直に走査する。
        // name と uuid は必ずこの順で出るとは限らないため、エントリ単位で切ってから拾う。
        for (String entry : json.split("\\}")) {
            String name = extract(entry, "\"name\"");
            String uuid = extract(entry, "\"uuid\"");
            if (name == null || uuid == null) {
                continue;
            }
            try {
                this.names.putIfAbsent(UUID.fromString(uuid.toLowerCase(Locale.ROOT)), name);
            } catch (IllegalArgumentException ignored) {
                // 壊れた行は黙って飛ばす。1件欠けても Planner が ERROR として拾う
            }
        }
    }

    private static String extract(String entry, String key) {
        int k = entry.indexOf(key);
        if (k < 0) {
            return null;
        }
        int colon = entry.indexOf(':', k + key.length());
        if (colon < 0) {
            return null;
        }
        int open = entry.indexOf('"', colon);
        if (open < 0) {
            return null;
        }
        int close = entry.indexOf('"', open + 1);
        if (close < 0) {
            return null;
        }
        return entry.substring(open + 1, close);
    }

    public Optional<String> nameOf(UUID uuid) {
        return Optional.ofNullable(this.names.get(uuid));
    }

    public int size() {
        return this.names.size();
    }
}
