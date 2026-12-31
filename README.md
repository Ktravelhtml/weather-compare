# ソラクラベ (SoraKurabe)

**ウェザーニュース / Yahoo!天気 / tenki.jp** の国内主要3社に加え、独自アンサンブル機械学習モデル **「ソラクラベAI」** の予報を横並びで比較できる、広告なしのマルチプラットフォーム天気アプリです。

- **iOS ネイティブ版**（SwiftUI / Liquid Glass / WidgetKit / `v2.4.0`）
- **Android ネイティブ版**（Kotlin / Jetpack Compose / アプリ内OTA更新 / `v5.3.4`）
- **Web 版 + API サーバー**（Node.js / 依存パッケージなし）
- **独自気象予報 AI エンジン**（Python / Ridge・ロジスティック回帰・LightGBM / 気象庁アメダス公式実測による毎日答え合わせ）

---

## 主な機能

### 1. 4社横並び天気比較（5分ごと / 1時間ごと / 今日明日 / 週間）
- **5分ごと**：気象庁 高解像度降水ナウキャスト
- **1時間ごと（48時間）**：横スクロール比較表（ウェザーニュース風のスティッキー日付ヘッダー付き）＋ 気温推移グラフ
- **今日・明日**：4社比較カード、傘判定、洗濯物の乾き予想、服装・体感・UV・WBGT、気圧（偏頭痛）グラフ、大気質・黄砂・星空・天気図・台風情報
- **週間（10日間）**：横スクロール4社比較表 ＋ 最高・最低気温グラフ（iOS / Android 統一UI）

### 2. 雨雲レーダー・防災（地震・警報）・ニュース・そらAI
- **レーダー**：高解像度降水ナウキャストのマップ表示・タイムライン再生
- **防災**：現在地の発表中警報・注意報、全国の警報・地震マップ（気象庁公式データ）
- **ニュース**：ウェザーニュース・tenki.jp の記事をアプリ内リーダーで広告なし閲覧
- **そらAI**：現在地の最新予報を踏まえた対話型ブリーフィング

### 3. ソラクラベAI（独自アンサンブル予報エンジン `ai-engine/`）
世界4大数値予報モデル（**JMA / ECMWF / GFS / ICON**）と国内3社の予報を統合し、**気象庁アメダス公式実測値**を唯一の正解として誤差補正・重み学習を行う自社予報パイプラインです。

- **3段階の自動進化**：
  - **V1（初期）**：世界4モデル × 過去1年分の実測データで Ridge回帰（最高・最低気温）＋ ロジスティック回帰（降水確率）
  - **V2（実運用30日〜）**：国内3社（WN / Yahoo / tenki.jp）を特徴量に統合、直近データ重視へ移行
  - **V3（実運用180日〜）**：LightGBM（40%）＋ 線形モデル（60%）のハイブリッド構成
- **公平なガチ成績表（全8社比較）**：
  - 毎日 `06:30 JST`（当日予報）・`18:30 JST`（翌日予報）に全8ソースの予報を**上書き不可（イミュータブル）で封印保存**
  - 毎日 `00:30 JST` に前日の気象庁アメダス実測を取得し自動採点
  - 毎週日曜 `03:00 JST` に Shadow 再学習し、検証精度が改善した場合のみ Active モデルを自動昇格
  - アプリ内の成績表は **「実運用・国内3社含む（全8社）」** と **「過去30日検証（参考）」** の2タブ構成（最高誤差・最低誤差・雨的中率と項目別有効日数を表示）
- **時系列イベント構造化による自然な日本語天気**：
  - 24時間の時間別予報から雨・雪・雷雨を連続区間イベントとして抽出し、`雨のち晴れ`・`くもり一時雨`・`雨のち晴れ 夜遅く再び雨`・`雨のち雪 早朝も雪` など矛盾のない日別天気を生成
  - 1時間・6時間・日別降水確率の統一較正および欠測ガードを搭載

---

## リポジトリ構成

```text
weather-compare/
├── server.js               # Web + 国内3社API + AIプロキシ（Node.js）
├── lib/                    # 国内3社スクレイパー（JST日付キャッシュ付き）・ニュース取得
├── public/                 # Web版フロントエンド
├── ai-engine/              # ソラクラベAI（Python / SQLite / 機械学習 / 自動スケジューラ）
│   ├── app.py              # HTTP API (:8090) & JSTスケジューラ & CLI
│   ├── collector.py        # 7ソース封印収集・気象庁アメダス実測取得・答え合わせ・データ隔離
│   ├── trainer.py          # V1/V2/V3学習・Shadow昇格・正式予報封印
│   ├── forecaster.py       # /api/ai-full 生成（48h/10d/成績表/時系列天気）
│   ├── db.py               # SQLiteスキーマ（WALモード）
│   └── test_engine.py      # 自動回帰テスト（41件・625通り天気網羅検証含む）
├── android/                # Android版「ソラクラベ」（Kotlin / Jetpack Compose）
├── ios/                    # iOS版「ソラクラベ」（SwiftUI / Liquid Glass / XcodeGen）
├── docker-compose.yml      # Web + AIエンジン本番コンテナ構成
├── .github/workflows/      # iOS (TestFlight) / Android CI ワークフロー
└── docs/                   # 設計仕様書（SORAKURABE-AI-SPEC.md 等）
```

---

## セットアップ・起動・テスト

### Web + AIエンジン（Docker Compose）
```bash
docker compose up -d --build
```
- Web / API：`http://localhost:3000`
- AIエンジン（内部）：`http://localhost:8090`（`/health`, `/status`, `/ai-full`, `/scoreboard`）

### AIエンジン 自動回帰テスト（41件）
```bash
docker exec sorakurabe-ai python -W default -m unittest /app/test_engine.py
```

### Web単体起動（Node.js 18+・依存パッケージなし）
```bash
npm start
# → http://localhost:3000
```

### Android ビルド（Kotlin / Jetpack Compose）
```powershell
cd android
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest assembleRelease
# 出力: android\app\build\outputs\apk\release\app-release.apk
```
- APIキー類（`nvidia.api.key`, `maps.api.key`）や署名鍵設定（`keystore.properties`）は `.gitignore` 対象で、ローカルまたは環境変数から注入します。

### iOS ビルド（SwiftUI / XcodeGen）
```bash
cd ios
xcodegen generate
```
- GitHub Actions（`.github/workflows/ios-build.yml`）から iOS シミュレータ単体テスト（XCTest）→ アーカイブ → TestFlight 自動アップロードまで実行できます。

---

## 個人利用モード／一般公開モードの切替（気象業務法への配慮）

独自AI予報（ソラクラベAI）は**個人・家族内の非公開利用**を前提としています。一般公開（3社比較モード）へ切り替える場合は、以下のフラグを `false` に統一するだけで全プラットフォームから独自AIの取得・表示を安全に除外できます。

| 対象 | 設定箇所 |
|---|---|
| AIエンジン / サーバー | 環境変数 `PRIVATE_AI_FORECAST_ENABLED=false` |
| Android | `android/local.properties`（または環境変数）`private.ai.forecast.enabled=false` |
| iOS | `ios/project.yml` の `PRIVATE_AI_FORECAST_ENABLED: "false"` |

---

## 注意事項・セキュリティ
- APIキー・秘密鍵（`.p8` / `.jks` / `local.properties`）は一切リポジトリに含めていません。
- 国内3サイトへのアクセスは JST 日付付き5分キャッシュにより負荷を最小限に抑えています（1サイト失敗してもアプリ全体は停止しません）。
- 各社の予報・ニュースには出典元リンクを明示しています。
