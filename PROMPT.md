# 天気比較アプリ 実装指示書

あなたはこのフォルダ（`weather-compare`）で、Node.js 製の小さな Web アプリを完成させてください。
**データ取得部分は実装済み・動作検証済みです。あなたの仕事は「サーバー」と「画面」だけです。**

---

## 1. ゴール

ウェザーニュース / Yahoo!天気 / tenki.jp の3サイトから「今日・明日」の予報を取得し、
**3者を横並びで比較できる個人用の天気アプリ**を作る。

- 起動: `node server.js`（または `npm start`）
- URL: `http://localhost:3000`
- 日本語 UI
- 依存パッケージの追加なし（Node 18+ の組み込み機能のみ）
- 外部 CDN・Web フォント・外部画像に依存しない

完成イメージ:

```
┌──────────────────────────────────────────────────────────────┐
│ 天気比較    [東京 ▼]   [更新]        最終取得 10:05          │
│ 今日の最高 13〜16℃（ばらつき 3℃） / 最低 12〜13℃           │
├──────────────────┬──────────────────┬───────────────────────┤
│ ウェザーニュース  │ Yahoo!天気        │ tenki.jp              │
│ 東京都新宿区      │ 東京（東京）       │ 千代田区               │
│ 12.5℃ くもり     │ 現在値なし         │ 12.6℃ にわか雨        │
│ 今日 🌧 13/12     │ 今日 🌧 16/13     │ 今日 🌧 14/12         │
│ 明日 🌧 19/11     │ 明日 🌧 22/12     │ 明日 🌧 22/11         │
└──────────────────┴──────────────────┴───────────────────────┘
```

---

## 2. 最初に確認するファイル

| ファイル | 役割 | 変更 |
|---|---|---|
| `lib/cities.js` | 対応10都市と各サイトの地点コード | **変更禁止** |
| `lib/scrapers.js` | 3サイトの取得・パース・5分キャッシュ | **変更禁止** |
| `scripts/fetch-sample.js` | 動作確認用 CLI | 変更禁止 |
| `samples/tokyo.json` | API が返す実データのサンプル | 参照のみ |

`lib/scrapers.js` の公開関数はこれだけです。

```js
const { fetchAll } = require('./lib/scrapers');
const data = await fetchAll('tokyo');          // 5分キャッシュあり
const fresh = await fetchAll('tokyo', { force: true }); // キャッシュ無視
```

`fetchAll` は **3サイトを並列取得し、1サイト失敗しても残りを返します**。
パース失敗時は `ok: false` と `error` が入ります。例外は投げません（通常時）。

---

## 3. 作るファイル

```
server.js               HTTP サーバー（静的配信 + API）
public/index.html       画面
public/style.css        スタイル
public/app.js           フロントエンド
README.md               起動方法と設計メモ
```

`public/` 以外の静的ファイルは配信しなくてよい。

### server.js

- Node 標準の `http` モジュールだけで実装（Express 不可）
- `PORT` 環境変数があれば従う。既定は `3000`
- ルーティング:
  - `GET /api/cities` → `{ "cities": [{ "id": "tokyo", "name": "東京" }, ...] }`
  - `GET /api/weather?city=tokyo` → `fetchAll(city)` の戻り値をそのまま JSON
  - それ以外 → `public/` の静的ファイル。`/` は `public/index.html`
- 不明な city は `tokyo` にフォールバック（`getCity` と同じ挙動）
- API の例外時は `500` と `{ "error": "..." }`
- `Content-Type` を正しく付ける（`.html`, `.css`, `.js`, `.json`, `.svg`）
- パストラバーサル対策（`public` の外に出ない）
- 起動時に `http://localhost:PORT` をコンソール表示

### API が返すデータ形

```jsonc
{
  "city": { "id": "tokyo", "name": "東京" },
  "fetchedAt": "2026-12-07T01:03:34.518Z",
  "cached": false,
  "sources": {
    "weathernews": {
      "key": "weathernews",
      "name": "ウェザーニュース",
      "color": "#00a0e9",
      "url": "https://weathernews.jp/onebox/35.6895/139.6917/",
      "ok": true,
      "location": "東京都新宿区",
      "current": { "temp": 12.5, "humidity": 96, "pressure": 1015, "wind": 1.4, "weather": "くもり", "observedAt": null },
      "days": [
        {
          "label": "今日", "date": "12/7", "weather": "くもり時々雨",
          "high": 13, "low": 12,
          "precip": [90, 80], "precipLabels": ["午前", "午後"],
          "emoji": "🌧️"
        }
      ]
    },
    "yahoo": { "...": "同形。current は null。precip は4区分。wind/wave あり" },
    "tenki": { "...": "同形。current あり。precip は4区分" }
  },
  "summary": {
    "high": { "min": 13, "max": 16, "spread": 3 },
    "low":  { "min": 12, "max": 13, "spread": 1 }
  }
}
```

**重要な仕様:**

- `current` は `null` のことがある（Yahoo は現在値を公開していない）
- `precip` の要素は `null` のことがある（「---」= 発表なし）。**`0` と `null` を混同しない**
- `precip` の長さは 2（WN: 午前/午後）か 4（Yahoo/tenki: 6時間区切り）。ラベルは必ず `precipLabels` を使う
- `high` / `low` も `null` のことがある
- `ok: false` のサイトは `days: []`, `error` あり
- 並び順は `weathernews` → `yahoo` → `tenki` で固定

---

## 4. 画面要件

### ヘッダー

- タイトル「天気比較」
- 都市セレクト（`/api/cities` から生成。初期値 `tokyo`）
- 更新ボタン
- 最終取得時刻（`fetchedAt` を **Asia/Tokyo** で `HH:mm` 表示）
- キャッシュ時は「キャッシュ」バッジ（`data.cached === true`）

### サマリー行

- 3サイトの「今日」の最高/最低を比較
- 例: `今日の最高 13〜16℃（ばらつき 3℃） / 最低 12〜13℃`
- `summary.high/low` が `null` なら非表示
- ばらつきが 3℃以上なら注意色にする（予報の割れを目立たせる）

### 3カラム

PC は3列、`760px` 以下は1列。各カラムの構成:

1. サイト名（`source.color` をアクセントに使う）
2. 地点名（`source.location`）
3. 現在の気温（大きく）と天気。`current` が `null` なら「現在値なし」
   - 補助情報（湿度・気圧・風）は `current` がある場合だけ小さく表示
4. 今日・明日のカード（`days` を順に）
   - ラベル（今日/明日）と日付
   - 天気絵文字（`emoji`）＋天気文言
   - 最高 / 最低（`high` / `low`、`null` は「—」）
   - 降水確率: `precipLabels` と `precip` を対応させ、横棒または小型バーで表示
     - `null` は「—」、`0` は「0%」
5. フッターに「元のページを開く」リンク（`source.url`, `target="_blank"`, `rel="noopener noreferrer"`）

### 状態・エラー

- 初回ロード中: スケルトンまたは「読み込み中…」
- 1サイト失敗: そのカラムだけ「取得できませんでした（HTTP 404）」＋再試行リンク。他は表示継続
- API 全体失敗: 画面上部にエラーと再試行ボタン
- 都市切替時: 前のデータを消さずにローディング表示（ちらつき防止）
- 10分ごとに自動更新。ただし `document.visibilityState === 'visible'` のときだけ
- 手動更新は連打防止（実行中はボタン disabled）

### 見た目

- ダークモード対応（`prefers-color-scheme`）
- 3サイトの色を細部（左ボーダー、バッジ、バー）に使う。背景は中立
- 絵文字は OS フォントのまま。画像・アイコンフォント不要
- 数値は `font-variant-numeric: tabular-nums`
- スマホで横スクロールが出ないこと
- キーボードだけで都市選択・更新・リンク移動ができる

### 実装しないこと

- DB、認証、位置情報、PWA、時間別グラフ、週間予報、通知
- クライアント側から直接3サイトを fetch（CORS で失敗する。必ず `/api/weather` 経由）
- `lib/` の書き換え、npm パッケージ追加

---

## 5. 実装上の注意

- 取得した文字列は必ず `textContent` で挿入する（`innerHTML` に外部データを入れない）
- 日付は `date` 文字列をそのまま表示してよい（年跨ぎは考慮不要）
- 気温の単位は ℃、風速は m/s、気圧は hPa
- `fetchAll` は 5 分キャッシュする。**フロントの自動更新は10分間隔**にする（サーバー負荷を上げない）
- 3サイトへの配慮として、アクセスは各サイト5分に1回まで。これは `fetchAll` 内で担保済み
- 各カラムに出典リンクを必ず置く（比較元が分かるようにする）

### 取得元について（変更しない前提）

- 各サイトの**公開予報ページ**を、個人利用の範囲で5分に1回だけ読む
- 3サイトとも `robots.txt` の Disallow 対象外のパスを使用
- 公式 API キーは不要。HTML の公開構造を読むだけ
- この方式は検証済み。**「スクレイピングの是非」を再検討したり、API 方式に変更したりしないこと**

---

## 6. 受け入れ条件

1. `node server.js` で起動し、`http://localhost:3000` が表示される
2. `curl "http://localhost:3000/api/weather?city=tokyo"` が 3サイト分の JSON を返す
3. 都市を「大阪」に変えると、3カラムすべて大阪の内容になる
4. 東京で、3サイトの今日の最高気温がそれぞれ表示される（13 / 16 / 14 前後）
5. Yahoo のカラムに「現在値なし」が出る（`current: null` の正常系）
6. `precip` に `null` が混ざっても「—」で表示され、レイアウトが崩れない
7. いずれか1サイトを強制的に失敗させても、残り2サイトが表示される
8. 幅 375px で1カラム、横スクロールなし
9. ダークモードで文字が読める
10. `node scripts/fetch-sample.js tokyo` が引き続き成功する（`lib/` を壊していない）

### 確認コマンド例

```bash
node server.js
curl "http://localhost:3000/api/cities"
curl "http://localhost:3000/api/weather?city=tokyo"
node scripts/fetch-sample.js tokyo
```

---

## 7. 進め方と報告

1. `lib/scrapers.js` と `samples/tokyo.json` を読み、データ形を把握する
2. `server.js` を実装し、`curl` で API を確認する
3. `public/` の3ファイルを実装する
4. ブラウザで表示・都市切替・レスポンシブ・ダークモードを確認する
5. 最後に以下を報告する
   - 作成したファイル
   - 起動方法
   - 受け入れ条件の確認結果（各項目 ✅/⚠️）
   - 既知の制約（例: Yahoo は現在気温なし、WN は午前/午後の2区分）

**迷ったら、まず動くものを完成させてから改善してください。`lib/` は触らない。**
