# nation2towny

自作の NationSystem（建国プラグイン）のデータを Towny へ一度だけ移すためのプラグイン。

**移行が終わったらサーバーから外すこと。** 常駐させる意味は無く、置いたままだと
誤って2回目の import を走らせる余地が残る。

## 何がどう移るか

| NationSystem | Towny | 備考 |
|---|---|---|
| 国 | **Town**（町） | 領土・国民・コア・国庫を持つ単位が対応する |
| 代表 | 町長 | |
| 国民 | 住民 | 名前は `usercache.json` から引く |
| 領土（チャンク） | TownBlock | `town_block_size` が 16 なので 1:1 |
| コア座標 | homeblock / spawn | コアのあるチャンクを homeblock にする |
| 国庫 balance | 町の口座 | Vault の経済が要る。無ければ警告だけ出して続行 |
| 同盟（加盟2国以上） | **Nation**（国） | 加盟1国だけの同盟は作らない |
| 属領 | 宗主と同じ Nation | Towny に上下関係が無いので対等になる。宗主が首都 |
| 国レベル 1〜10 | — | Towny のレベルは住民数から毎回計算される導出値で、保存先が無い |
| 債務 / 貢献度 / 戦争データ | — | 移さない |

## 使い方

1. Towny を入れて一度起動し、`plugins/Towny/settings/config.yml` を次のようにする

   ```yaml
   claiming:
     town_block_ratio: 7         # 上限 = 10 + 住民数 × 7
     new_town_bonus_claims: 10
   filters_colour_chat:
     regex:
       name_check_regex: '...'   # 空白・読点・全角カッコを通すなら広げる
   ```

   **`claiming.town_block_limit`（上限そのものの頭打ち）も必ず確認すること。**
   ここが低いと 10 + 住民数×7 より先にそちらが効く。

2. 停止中にコピーした `usercache.json` を `plugins/nation2towny/` に置く

   統合版（Floodgate）のプレイヤーは Mojang の API では引けないので、
   **usercache が唯一の手段**。稼働中のファイルは古いエントリが押し出されるため、
   停止中に取ったものを使うこと。

3. `plugins/nation2towny/config.yml` に NationSystem の MySQL 接続情報を書く

   読むだけで一切書き込まない。**このリポジトリに本番の値を入れないこと。**

4. `/n2t check` — Towny には触らず、何が作られるかと問題だけを出す
5. 問題が無ければ `safety.dry-run` を `false` にして `/n2t import`
6. `/t list` と `/towny map` で確認したら、このプラグインを外す

`/n2t report` で直近の check の問題を全部出せる。

## 設計

- **判断は `Planner` に全部集めてある。** `TownyWriter` は決まったものを書くだけで、
  条件分岐も差し替えもしない。だから `check` で見た内容と実際に書かれるものが必ず一致する
- Towny のデータファイルを外から組み立てず **API を通す**。UUID の索引・保存・整合を
  Towny 自身に任せられるので、Towny のバージョンが上がっても壊れにくい
- 途中で失敗した町があっても他は続ける。全部やり直すより、失敗した町だけを
  後から手当てするほうが実際には早い

## ビルド

```bash
bash build.sh        # dist/nation2towny-<version>.jar が出る
```

`libs/` に Towny の jar を置くこと（リポジトリには入れていない）。
paper-api と adventure 一式は `../NationSystem/libs/` を借りる。
MySQL ドライバは同梱しない。Paper が `libraries/com/mysql/mysql-connector-j` を
展開しているので実行時に拾われる。
