import os
import sqlite3
from contextlib import contextmanager
from config import DB_PATH

SCHEMA_SQL = """
PRAGMA journal_mode=WAL;
PRAGMA synchronous=NORMAL;
PRAGMA busy_timeout=10000;

-- 7ソースの日次予報スナップショット（リーク防止のため 06:30 / 18:30 JST 封印値のみ）
CREATE TABLE IF NOT EXISTS forecast_snapshots (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    city_id TEXT NOT NULL,
    target_date TEXT NOT NULL,       -- YYYY-MM-DD (JST)
    lead_days INTEGER NOT NULL,      -- 0=当日06:30, 1=前日18:30
    source_id TEXT NOT NULL,
    issued_at TEXT NOT NULL,
    tmax REAL,
    tmin REAL,
    precip_prob REAL,                -- 0..100 (%)
    precip_mm REAL,                  -- 日降水予想量 (mm)
    weather_code TEXT,
    wind_speed REAL,
    wind_dir REAL,
    humidity REAL,
    pressure REAL,
    is_bootstrap INTEGER NOT NULL DEFAULT 0,
    UNIQUE(city_id, target_date, lead_days, source_id)
);
CREATE INDEX IF NOT EXISTS idx_snap_lookup ON forecast_snapshots(city_id, target_date, lead_days);

-- 気象庁公式実測値（Ground Truth: アメダス point JSON / 初期ブートストラップのみ daily_s1.php）
CREATE TABLE IF NOT EXISTS amedas_observations (
    city_id TEXT NOT NULL,
    obs_date TEXT NOT NULL,          -- YYYY-MM-DD (JST)
    station_id TEXT NOT NULL,
    obs_tmax REAL,
    obs_tmin REAL,
    obs_precip_sum REAL,
    obs_rain_1mm INTEGER,            -- 0 / 1
    obs_sun_hours REAL,
    obs_humidity REAL,
    obs_pressure REAL,
    obs_weather_summary TEXT,
    source_kind TEXT NOT NULL DEFAULT 'amedas_point', -- 'amedas_point' | 'jma_daily_s1'
    fetched_at TEXT NOT NULL,
    PRIMARY KEY (city_id, obs_date)
);

-- 毎日のガチ答え合わせスコア（実運用で事前封印された予報のみ。過去検証は混ぜない）
CREATE TABLE IF NOT EXISTS daily_scores (
    city_id TEXT NOT NULL,
    target_date TEXT NOT NULL,
    lead_days INTEGER NOT NULL,
    source_id TEXT NOT NULL,
    abs_err_tmax REAL,
    abs_err_tmin REAL,
    rain_pred_prob REAL,             -- 0..1
    rain_hit INTEGER,                -- 0 / 1 (しきい値50%)
    brier_score REAL,                -- (p - y)^2
    PRIMARY KEY (city_id, target_date, lead_days, source_id)
);
CREATE INDEX IF NOT EXISTS idx_scores_date ON daily_scores(city_id, target_date);

-- 過去検証（直近30日未見ホールドアウト・ブートストラップ）専用スコア（実運用成績と完全分離）
CREATE TABLE IF NOT EXISTS backtest_scores (
    city_id TEXT NOT NULL,
    target_date TEXT NOT NULL,
    lead_days INTEGER NOT NULL,
    source_id TEXT NOT NULL,
    abs_err_tmax REAL,
    abs_err_tmin REAL,
    rain_pred_prob REAL,
    rain_hit INTEGER,
    brier_score REAL,
    PRIMARY KEY (city_id, target_date, lead_days, source_id)
);
CREATE INDEX IF NOT EXISTS idx_bt_scores_date ON backtest_scores(city_id, target_date);

-- 自動学習モデルのバージョン管理（Shadow -> Active 昇格履歴）
CREATE TABLE IF NOT EXISTS model_versions (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    city_id TEXT NOT NULL,
    target TEXT NOT NULL,            -- 'tmax' | 'tmin' | 'rain'
    lead_days INTEGER NOT NULL,
    stage TEXT NOT NULL,             -- 'v1' | 'v2' | 'v3'
    features_json TEXT NOT NULL,
    weights_json TEXT NOT NULL,
    artifact_blob BLOB,
    train_samples INTEGER NOT NULL DEFAULT 0,
    val_samples INTEGER NOT NULL DEFAULT 0,
    val_mae REAL,
    val_brier REAL,
    is_active INTEGER NOT NULL DEFAULT 0,
    promoted_note TEXT,
    trained_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_models_active ON model_versions(city_id, target, lead_days, is_active);

-- 独自AIが事前封印した予測値（一度正式保存した予報は上書き不可・改ざん防止）
CREATE TABLE IF NOT EXISTS ai_predictions (
    city_id TEXT NOT NULL,
    target_date TEXT NOT NULL,
    lead_days INTEGER NOT NULL,
    model_version_ids_json TEXT,
    pred_tmax REAL,
    pred_tmax_err REAL,              -- 予測幅 (±℃)
    pred_tmin REAL,
    pred_tmin_err REAL,
    pred_rain_prob REAL,             -- 0..100 (%)
    confidence TEXT,                 -- 'high' | 'medium' | 'low'
    weights_json TEXT,               -- 今回信頼した各ソースの重み内訳
    stage TEXT,
    generated_at TEXT NOT NULL,
    PRIMARY KEY (city_id, target_date, lead_days)
);

-- 再計算時の別履歴テーブル（正式封印済み ai_predictions は決して上書きしない）
CREATE TABLE IF NOT EXISTS ai_prediction_revisions (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    city_id TEXT NOT NULL,
    target_date TEXT NOT NULL,
    lead_days INTEGER NOT NULL,
    model_version_ids_json TEXT,
    pred_tmax REAL,
    pred_tmax_err REAL,
    pred_tmin REAL,
    pred_tmin_err REAL,
    pred_rain_prob REAL,
    confidence TEXT,
    weights_json TEXT,
    stage TEXT,
    generated_at TEXT NOT NULL,
    note TEXT
);

-- 実行ログ（運用監視用）
CREATE TABLE IF NOT EXISTS job_runs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    job_name TEXT NOT NULL,
    started_at TEXT NOT NULL,
    finished_at TEXT,
    status TEXT NOT NULL,
    summary TEXT
);

-- 不正時刻（事後・遅延発表）で隔離された採点レコード（実運用成績から完全除外）
CREATE TABLE IF NOT EXISTS quarantined_scores (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    city_id TEXT NOT NULL,
    target_date TEXT NOT NULL,
    lead_days INTEGER NOT NULL,
    source_id TEXT NOT NULL,
    abs_err_tmax REAL,
    abs_err_tmin REAL,
    rain_pred_prob REAL,
    rain_hit INTEGER,
    brier_score REAL,
    issued_at TEXT,
    reason TEXT,
    quarantined_at TEXT NOT NULL
);

-- 不正時刻（事後・遅延発表）で隔離された実運用スナップショット（学習から完全除外）
CREATE TABLE IF NOT EXISTS quarantined_snapshots (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    city_id TEXT NOT NULL,
    target_date TEXT NOT NULL,
    lead_days INTEGER NOT NULL,
    source_id TEXT NOT NULL,
    issued_at TEXT NOT NULL,
    tmax REAL,
    tmin REAL,
    precip_prob REAL,
    precip_mm REAL,
    reason TEXT,
    quarantined_at TEXT NOT NULL
);
"""


def init_db(db_path: str = DB_PATH) -> None:
    os.makedirs(os.path.dirname(db_path), exist_ok=True)
    conn = sqlite3.connect(db_path, timeout=30.0)
    try:
        conn.executescript(SCHEMA_SQL)
        # 既存DBマイグレーション:
        # daily_scores に混在していた過去検証(ai_blendでai_predictionsに無い行)とbootstrap行を backtest_scores へ退避・分離
        conn.execute(
            """
            INSERT OR IGNORE INTO backtest_scores
            (city_id, target_date, lead_days, source_id, abs_err_tmax, abs_err_tmin, rain_pred_prob, rain_hit, brier_score)
            SELECT ds.city_id, ds.target_date, ds.lead_days, ds.source_id,
                   ds.abs_err_tmax, ds.abs_err_tmin, ds.rain_pred_prob, ds.rain_hit, ds.brier_score
            FROM daily_scores ds
            WHERE (
                ds.source_id = 'ai_blend'
                AND NOT EXISTS (
                    SELECT 1 FROM ai_predictions ap
                    WHERE ap.city_id = ds.city_id AND ap.target_date = ds.target_date AND ap.lead_days = ds.lead_days
                )
            ) OR (
                ds.source_id != 'ai_blend'
                AND EXISTS (
                    SELECT 1 FROM forecast_snapshots fs
                    WHERE fs.city_id = ds.city_id AND fs.target_date = ds.target_date
                      AND fs.lead_days = ds.lead_days AND fs.source_id = ds.source_id
                      AND fs.is_bootstrap = 1
                )
            )
            """
        )
        conn.execute(
            """
            DELETE FROM daily_scores
            WHERE (
                source_id = 'ai_blend'
                AND NOT EXISTS (
                    SELECT 1 FROM ai_predictions ap
                    WHERE ap.city_id = daily_scores.city_id AND ap.target_date = daily_scores.target_date AND ap.lead_days = daily_scores.lead_days
                )
            ) OR (
                source_id != 'ai_blend'
                AND EXISTS (
                    SELECT 1 FROM forecast_snapshots fs
                    WHERE fs.city_id = daily_scores.city_id AND fs.target_date = daily_scores.target_date
                      AND fs.lead_days = daily_scores.lead_days AND fs.source_id = daily_scores.source_id
                      AND fs.is_bootstrap = 1
                )
            )
            """
        )
        conn.commit()
    finally:
        conn.close()


@contextmanager
def get_conn(db_path: str = DB_PATH):
    conn = sqlite3.connect(db_path, timeout=30.0)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA busy_timeout=10000;")
    try:
        yield conn
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()
