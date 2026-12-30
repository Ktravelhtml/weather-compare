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

-- 毎日のガチ答え合わせスコア（独自AI含む8者横並び）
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

-- 独自AIが事前封印した予測値（アプリ応答・将来の答え合わせ両方で使用）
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

-- 実行ログ（運用監視用）
CREATE TABLE IF NOT EXISTS job_runs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    job_name TEXT NOT NULL,
    started_at TEXT NOT NULL,
    finished_at TEXT,
    status TEXT NOT NULL,
    summary TEXT
);
"""


def init_db(db_path: str = DB_PATH) -> None:
    os.makedirs(os.path.dirname(db_path), exist_ok=True)
    with sqlite3.connect(db_path, timeout=30.0) as conn:
        conn.executescript(SCHEMA_SQL)
        conn.commit()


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
