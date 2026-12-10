# 天気比較アプリ — 引き継ぎパッケージ

ウェザーニュース / Yahoo!天気 / tenki.jp の「今日・明日」を横並びで比較する個人用アプリの素材一式です。

## 役割分担

| 担当 | 内容 | 状態 |
|---|---|---|
| スクレイピング担当（済） | 3サイトの取得・パース・正規化・キャッシュ | 完了・10都市で検証済み |
| Claude（これから） | HTTP サーバーと画面の実装 | `PROMPT.md` を渡す |

## 中身

```
PROMPT.md                 Claude への実装指示書（これを渡す）
lib/cities.js             対応10都市と各サイトの地点コード
lib/scrapers.js           取得・パース・5分キャッシュ（依存パッケージなし）
scripts/fetch-sample.js   動作確認 CLI
samples/tokyo.json       API が返す実データのサンプル
```

## 動作確認

```bash
cd weather-compare
node scripts/fetch-sample.js tokyo
node scripts/fetch-sample.js          # 全10都市
```

3サイトとも `OK` になり、今日・明日の気温と降水確率が出れば正常です。

## Claude への渡し方

### Claude Code を使う場合（おすすめ）

このフォルダで Claude Code を開き、こう伝えます。

```
PROMPT.md を読んで、その通りに実装してください。
lib/ は変更しないでください。完了したら受け入れ条件の確認結果を報告してください。
```

### Claude のチャットを使う場合

`PROMPT.md` の全文を貼り、`lib/cities.js`・`lib/scrapers.js`・`samples/tokyo.json` を添付します。
ただしローカルで `node server.js` を動かす必要があるため、最終的には Claude Code か手元の実行環境が必要です。

## 設計メモ

- **取得はサーバー側のみ**。ブラウザから3サイトを直接 fetch すると CORS で失敗します。
- **5分キャッシュ**。各サイトへのアクセスは最大12回/時。`fetchAll` 内で担保。
- **1サイト失敗しても全体は落ちない**。`Promise.allSettled` + サイト単位の `ok` フラグ。
- **現在気温**: ウェザーニュースと tenki.jp は観測値あり。Yahoo!天気の予報ページには現在値がないため `null`（画面では「現在値なし」）。
- **降水確率の区切り**: WN は午前/午後、Yahoo と tenki は6時間×4区分。`precipLabels` を必ず使う。
- **`null` と `0` は別物**。「---（発表なし）」は `null`、0% は `0`。
- 各カラムに元ページへのリンクを置き、出典を明示します。

## アプリの起動（実装済み）

```bash
cd weather-compare
npm start            # または node server.js
# → http://localhost:3000
PORT=8080 npm start  # ポート変更
```

Node 18 以上。依存パッケージなし。

### 構成

```
server.js          http モジュールだけのサーバー（静的配信 + API）
public/index.html  画面
public/style.css   スタイル（ダークモード / 760px 以下で1列）
public/app.js      フロントエンド（外部データは textContent のみで挿入）
public/icon.svg    アプリアイコン（ファビコン兼用）
```

### API

- `GET /api/cities` → `{ cities: [{ id, name }] }`
- `GET /api/weather?city=tokyo` → `fetchAll(city)` の戻り値（不明な city は tokyo）。例外時は 500 `{ error }`
- `force` はあえて公開していません（手動更新でも各サイトへは5分に1回まで）。

### 実装メモ

- 自動更新は10分ごと、`document.visibilityState === 'visible'` のときだけ。非表示中に10分過ぎた場合は復帰時に1回更新。
- 都市切替中は前のデータを薄く残してローディング表示。選んだ都市は localStorage に保存。
- 静的配信は `public/` の外へ出るパスを 403/404 で拒否。
- 1サイト失敗の動作確認: `SIMULATE_FAIL=yahoo npm start`（カンマ区切りで複数可）。

## 都市を追加する

`lib/cities.js` の `CITIES` に1行追加します。

```js
{ id: 'naha', name: '那覇', tenki: '10/50/9110/47201', yahoo: '47/9110', lat: 26.2124, lon: 127.6809 },
```

- `tenki`: `https://tenki.jp/forecast/{tenki}/` のパス
- `yahoo`: `https://weather.yahoo.co.jp/weather/jp/{yahoo}.html` のパス（北海道の一部は `1b/1400` 形式）
- `lat` / `lon`: Weathernews の onebox URL 用

コードは各サイトの地点ページ URL から確認できます。

## 注意

- 個人利用・非公開を前提とした小さなアプリです。
- 各サイトの公開予報ページを5分に1回だけ読みます。robots.txt の Disallow 対象外のパスを使用しています。
- サイトの HTML 構造が変わるとパーサーが失敗します。その場合は `lib/scrapers.js` の該当箇所を修正してください（失敗時は `ok: false` になるだけで、アプリ全体は落ちません）。

## Android 版「ソラクラベ」（Kotlin / Jetpack Compose）

`android/` がネイティブアプリです。サーバー不要でスマホ単体で動きます。

- タブ: **今日・明日**（3サイトのカード）／**1時間ごと**（48時間を横スクロールで3サイト比較。天気・気温・降水量mm、tenki は降水確率も）／**週間**（日付×3サイトの表。最高気温の差が3℃以上で「差」表示）
- 取得元ページ: WN onebox（今日明日・1時間・週間すべて）、tenki.jp 予報ページ（今日明日・1時間）＋10日間ページ、Yahoo!天気 予報ページ（今日明日・週間）＋市区町村ページ（3時間ごと）
- ページ（URL）ごとに5分キャッシュ。タブを開いたときに必要なページだけ取得。表示中は10分ごとに自動更新
- 解析は `app/src/main/java/app/sorakurabe/data/Parsers.kt`（今日・明日は lib/scrapers.js と同じ規則を Kotlin に移植）

```powershell
cd android
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleRelease   # → app\build\outputs\apk\release\app-release.apk
```

解析テスト（保存した HTML で確認）: `HTML_DIR=<htmlを置いたフォルダ> ./gradlew :app:testDebugUnitTest`
