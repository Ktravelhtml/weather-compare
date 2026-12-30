# そらくらべ 独自・自動成長気象予報モデル 仕様書（v1）

- **作成日**: 2026-12-30
- **対象プロジェクト**: `weather-compare`（そらくらべ）
- **目的**: 既存の 3 社（ウェザーニュース / Yahoo!天気 / tenki.jp）＋世界 4 数値予報モデル（JMA / ECMWF / GFS / ICON）を統合し、**気象庁アメダスの実測値で毎日答え合わせしながら自動で成長し続ける独自予報モデル**を構築する。

---

## 0. コンセプトと法的境界

| 項目 | 仕様 |
|---|---|
| モデル愛称 | **SoraKurabe Blend（そらくらべ AI 予報）** |
| コア価値 | 「複数予報を並べる」から一歩進み、**各社のクセ（高めに出がち・雨を外しやすい等）と地形・季節の偏りを自動学習して補正した独自予報**と、**直近 30 日のガチ的中ランキング**を提示する |
| 法的境界（気象業務法） | **個人・家族内の非公開利用限定**。気象庁の予報業務許可なく不特定多数へ独自予想を配信することは禁止のため、アプリ公開時は独自予想値を非表示にし既存 3 社比較のみとする設定フラグ（`PRIVATE_AI_FORECAST_ENABLED`）を持つ |
| 先行対象地点 | **尼崎（`34.7336, 135.4064`）** を第 1 検証地点とし、既存 10 都市（札幌〜福岡）へ展開 |

---

## 1. 「答え合わせの罠」を避ける正解データ設計

2026-12-30 の尼崎 903 日バックテストで、Open-Meteo の過去実績 API（`archive-api`）は ECMWF 製の再解析（ERA5）がベースのため、`ecmwf_ifs025` が身内びいきで不自然に `0.18°C` になる罠を確認した。

そのため、本システムでは **正解データ（Ground Truth）に気象庁アメダスの公式実測値のみを使用** する。

- **アメダス公式 API**:
  - `https://www.jma.go.jp/bosai/amedas/data/point/{stationId}/{YYYYMMDD}_{HH}.json`（無料・公式 JSON）
- **地点 → アメダス観測所マッピング（例）**:
  - **尼崎**（`34.7336, 135.4064`）→ 最寄り観測所 **豊中（`62037`）**（約 7km）＋ 補助参照 **大阪（`62078`）**
  - **東京** → 東京（`44132`）、**大阪** → 大阪（`62078`）、**神戸** → 神戸（`63518`）など全 11 地点に対応表を定義
- **記録する正解値（日次・JST 0:00〜24:00）**:
  - 実測最高気温 `obs_tmax`（℃）
  - 実測最低気温 `obs_tmin`（℃）
  - 実測日降水量 `obs_precip_sum`（mm）および 1mm 以上降雨フラグ `obs_rain_1mm`（0 / 1）

---

## 2. 入力ソース（計 7 ソース統合）

| 区分 | ソース ID | 取得元 | 取得する予報項目 |
|---|---|---|---|
| **国内 3 サイト** | `weathernews` | そらくらべ既存パーサー | 今日・明日の最高/最低気温、午前/午後降水確率、天気 |
| **国内 3 サイト** | `yahoo` | そらくらべ既存パーサー | 今日・明日の最高/最低気温、6h×4降水確率、天気 |
| **国内 3 サイト** | `tenki` | そらくらべ既存パーサー | 今日・明日の最高/最低気温、6h×4降水確率、天気 |
| **世界 4 モデル** | `jma_seamless` | Open-Meteo API | 最高/最低気温、降水量、風速、湿度、気圧（今日・明日） |
| **世界 4 モデル** | `ecmwf_ifs025` | Open-Meteo API | 同上 |
| **世界 4 モデル** | `gfs_seamless` | Open-Meteo API | 同上 |
| **世界 4 モデル** | `icon_seamless` | Open-Meteo API | 同上 |

- **リーク防止（最重要ルール）**:
  - 「明日の予報」を評価するときは、必ず **前日 18:30 JST 時点に保存したスナップショット（`lead_days = 1`）** だけを使う。
  - 「今日の予報」を評価するときは、必ず **当日 06:30 JST 時点に保存したスナップショット（`lead_days = 0`）** だけを使う。

---

## 3. 予測ターゲットとアプリへの出力

| 出力項目 | 内容 |
|---|---|
| `pred_tmax` / `pred_tmin` | 補正済みの予想最高・最低気温（℃）＋ 予測幅（例: `±1.1°C`） |
| `pred_rain_prob` | 1mm 以上降る較正済み確率（0〜100%） |
| `confidence` | 信頼度（`high` / `medium` / `low`）。7 ソース間のばらつき（スプレッド）と直近誤差から算出 |
| `model_weights` | 今回の予報でどのソースを何％信頼したかの内訳（透明性） |
| `scoreboard` | 直近 30 日 / 90 日の **独自 AI vs WN vs Yahoo vs tenki.jp vs 世界 4 モデル** のガチ成績表（気温 MAE・雨的中率・Brier Score） |

---

## 4. 自動成長アーキテクチャ（劣化防止ガード付き）

```mermaid
flowchart LR
  Snap["毎日 06:30 / 18:30\n7ソース予報スナップショット保存"] --> DB[("SQLite WAL")]
  Obs["翌日 00:30\n気象庁アメダス実測値取得・答え合わせ"] --> DB
  DB --> Train["毎週日曜 03:00\n自動再学習 (Shadow モデル作成)"]
  Train --> Eval{"直近30日 未見テストで\n現行Activeより改善？"}
  Eval -->|YES| Promote["Active に自動昇格"]
  Eval -->|NO| Keep["現行Activeを維持（劣化防止）"]
```

### 段階的なモデル進化（データ量に応じた過学習防止）

| ステージ | 蓄積データ量 | 採用アルゴリズム | 特徴量 |
|---|---|---|---|
| **v1（初日ブートストラップ）** | Open-Meteo `previous-runs` 過去 1〜2 年分 × 気象庁過去観測 | **Ridge 回帰（気温）＋ L2 ロジスティック回帰（降雨）** | 世界 4 モデル予測値、モデル間スプレッド、季節 `sin/cos(doy)` |
| **v2（1〜3 ヶ月目）** | 国内 3 サイト実ログ 30〜90 日蓄積 | **時間減衰重み付き Ridge / Logistic**（直近 60 日を重視） | 上記 ＋ **WN / Yahoo / tenki.jp の気温・降水確率**（計 7 ソース） |
| **v3（半年〜1 年目）** | 四季 1 周（180〜365 日以上） | **Ridge + LightGBM ブレンド**（非線形な地形・季節クセを学習） | 上記 ＋ 気圧変化・風向（六甲おろし/海風）・湿度・前日誤差 |

### 絶対に劣化させない「Shadow → Active」昇格ルール
- 毎週日曜 03:00 JST に新モデル（`Shadow`）を自動学習する。
- **直近 30 日の未見データ（時間順ホールドアウト）** で、現行 `Active` モデルと MAE（気温）および Brier Score（雨）を比較する。
- **改善した時だけ `Active` に昇格** し、悪化した場合は旧モデルを維持する（天候異常やサイト HTML 変更による汚染をブロック）。

---

## 5. SQLite データモデル（超軽量・1 年で数 MB）

| テーブル | 主キー・主なカラム |
|---|---|
| `forecast_snapshots` | `UNIQUE(city_id, target_date, lead_days, source_id)`。`issued_at`, `tmax`, `tmin`, `precip_prob`, `precip_mm`, `weather_code`, `wind_dir`, `pressure` |
| `amedas_observations` | `PRIMARY KEY (city_id, obs_date)`。`station_id`, `obs_tmax`, `obs_tmin`, `obs_precip_sum`, `obs_rain_1mm`, `fetched_at` |
| `daily_scores` | `PRIMARY KEY (city_id, target_date, lead_days, source_id)`。`abs_err_tmax`, `abs_err_tmin`, `rain_hit`, `brier_score` |
| `model_versions` | `PRIMARY KEY (id)`。`city_id`, `target (tmax\|tmin\|rain)`, `lead_days`, `stage (v1\|v2\|v3)`, `weights_json`, `val_mae`, `val_brier`, `is_active`, `trained_at` |
| `ai_predictions` | `PRIMARY KEY (city_id, target_date, lead_days)`。`model_version_id`, `pred_tmax`, `pred_tmin`, `pred_rain_prob`, `confidence`, `generated_at` |

- **運用負荷（GCP 12GB 共存時）**: 常駐メモリ 50〜80 MB 程度、1 日の処理時間は合計 10 秒未満（Brew にも News Blend にも影響ゼロ）。

---

## 6. そらくらべ API & UI 拡張案

- `GET /api/ai-forecast?city=amagasaki`
  - 独自 AI の今日・明日予報、予測幅、信頼度、各ソースの重み内訳を返す。
- `GET /api/scoreboard?city=amagasaki&days=30`
  - 直近 30 日間の「独自 AI vs WN vs Yahoo vs tenki.jp vs 世界 4 モデル」の気温平均誤差・雨的中率ランキングと、週ごとの精度推移（成長グラフ用データ）を返す。
- **UI**: 既存の 3 社横並びカードの先頭に **「AI ブレンド（信頼度：高）」** カードを追加し、タップで根拠（各社重み）と **30 日成績表** を開ける。

---

## 7. 実装ロードマップ

| Phase | 内容 | 所要目安 |
|---|---|---|
| **Phase 1: 自動収集＆答え合わせロガー先行稼働** | 尼崎＋既存 10 都市について、毎日 06:30 / 18:30 の 7 ソース予報保存 ＋ 翌日 00:30 のアメダス自動答え合わせを稼働（**1 日早く始めるほどデータが貯まる**） | 半日〜1 日 |
| **Phase 2: v1 初期学習＆API 公開** | Open-Meteo `previous-runs` × 気象庁過去観測で v1（Ridge + Logistic）を学習し、`/api/ai-forecast` と `/api/scoreboard` を公開 | 1〜2 日 |
| **Phase 3: 7 ソース自動成長＆UI 統合** | 30 日分貯まった国内 3 社を特徴量に合流、日曜自動再学習（Shadow → Active 昇格）とそらくらべ UI カード＆成績表を実装 | 蓄積後 1〜2 日 |
