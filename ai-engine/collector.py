import datetime
import json
import os
import re
import time
import urllib.request
from zoneinfo import ZoneInfo

from config import CITIES, DB_PATH, GLOBAL_MODELS, WEATHER_API_BASE
from db import get_conn

JST = ZoneInfo("Asia/Tokyo")
UA = "SoraKurabeAI/1.0 (+https://github.com/Ktravelhtml/weather-compare)"


def _get_json(url: str, timeout: int = 20):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode("utf-8"))


def _get_text(url: str, timeout: int = 20) -> str:
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read().decode("utf-8", errors="ignore")


def _safe_float(v):
    if v is None:
        return None
    if isinstance(v, (int, float)):
        return float(v)
    s = str(v).strip()
    m = re.search(r"-?\d+(?:\.\d+)?", s)
    return float(m.group(0)) if m else None


def _max_precip_prob(probs) -> float | None:
    if not probs:
        return None
    vals = [float(p) for p in probs if p is not None]
    return max(vals) if vals else None


def _pick_day_entry(days: list, target_date: datetime.date, lead_days: int):
    """重要度S1: 日付フィールドがある場合は厳密に日付一致する予報のみ採用し、
    日付変更時のキャッシュ残存データ（例: 1/1の予報を1/2に流用）を絶対に採用しない。
    """
    if not days:
        return None
    target_iso = target_date.isoformat()
    target_md = f"{target_date.month}/{target_date.day}"
    target_md_pad = f"{target_date.month:02d}/{target_date.day:02d}"
    has_any_date = any(bool(d.get("date")) for d in days if isinstance(d, dict))
    for d in days:
        if not isinstance(d, dict):
            continue
        raw_d = str(d.get("date") or "").strip()
        if raw_d in (target_iso, target_md, target_md_pad):
            return d
    if has_any_date:
        # 日付フィールドが存在するのに一致する日が無い → 別日の予報を絶対に流用しない
        return None
    label = "今日" if lead_days == 0 else "明日"
    for d in days:
        if isinstance(d, dict) and d.get("label") == label:
            return d
    return None


def _get_json_with_retry(url: str, timeout: int = 35, retries: int = 3, backoff: float = 2.0) -> dict:
    """タイムアウトや一時エラー(429/5xx)に対して指数バックオフ付きで自動再試行する。"""
    last_err = None
    for attempt in range(retries):
        try:
            return _get_json(url, timeout=timeout)
        except Exception as e:
            last_err = e
            if attempt + 1 < retries:
                time.sleep(backoff * (2 ** attempt))
    raise last_err


def collect_snapshots(lead_days: int, target_date: datetime.date | None = None, db_path: str = DB_PATH) -> dict:
    """7ソース（国内3社 + 世界4数値予報モデル）の予報を封印保存する。
    lead_days=0: 当日分（06:30 JST 実行）
    lead_days=1: 翌日分（18:30 JST 実行）
    ※ 公平比較(A3): 正式保存済み(is_bootstrap=0)の予報は再試行でも上書き不可。欠損分のみ追加取得する。
    """
    now_jst = datetime.datetime.now(JST)
    if target_date is None:
        target_date = now_jst.date() + datetime.timedelta(days=lead_days)
    target_str = target_date.isoformat()
    issued_at = now_jst.isoformat(timespec="seconds")

    saved_domestic = 0
    preserved_domestic = 0
    saved_global = 0
    preserved_global = 0
    errors = []

    base_url = os.environ.get("WEATHER_API_BASE", WEATHER_API_BASE).rstrip("/")

    with get_conn(db_path) as conn:
        for city in CITIES:
            cid = city["id"]
            existing_live = {
                r["source_id"]
                for r in conn.execute(
                    """
                    SELECT source_id FROM forecast_snapshots
                    WHERE city_id = ? AND target_date = ? AND lead_days = ? AND is_bootstrap = 0
                      AND (tmax IS NOT NULL OR tmin IS NOT NULL OR precip_prob IS NOT NULL OR precip_mm IS NOT NULL)
                    """,
                    (cid, target_str, lead_days),
                ).fetchall()
            }

            # 1) 国内3サイト（未保存・無効分のみ取得・保存し、有効な既存封印値は上書きしない）
            missing_dom = [s for s in ("weathernews", "yahoo", "tenki") if s not in existing_live]
            preserved_domestic += 3 - len(missing_dom)
            if missing_dom:
                try:
                    api_url = f"{base_url}/api/weather?city={cid}"
                    payload = _get_json(api_url, timeout=25)
                    sources = payload.get("sources") or {}
                    for src_id in missing_dom:
                        sdata = sources.get(src_id) or {}
                        if not sdata.get("ok"):
                            continue
                        day = _pick_day_entry(sdata.get("days") or [], target_date, lead_days)
                        if not day:
                            continue
                        tmax = _safe_float(day.get("high"))
                        tmin = _safe_float(day.get("low"))
                        pprob = _max_precip_prob(day.get("precip"))
                        wcode = day.get("weather") or None
                        # 重要度S2: high/low/precip がすべて null の空データは正式保存しない
                        if tmax is None and tmin is None and pprob is None:
                            continue
                        conn.execute(
                            """
                            INSERT INTO forecast_snapshots
                            (city_id, target_date, lead_days, source_id, issued_at, tmax, tmin, precip_prob, weather_code, is_bootstrap)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                            ON CONFLICT(city_id, target_date, lead_days, source_id) DO UPDATE SET
                                issued_at=excluded.issued_at,
                                tmax=excluded.tmax,
                                tmin=excluded.tmin,
                                precip_prob=excluded.precip_prob,
                                weather_code=excluded.weather_code,
                                is_bootstrap=0
                            WHERE forecast_snapshots.is_bootstrap = 1
                               OR (forecast_snapshots.tmax IS NULL AND forecast_snapshots.tmin IS NULL
                                   AND forecast_snapshots.precip_prob IS NULL AND forecast_snapshots.precip_mm IS NULL)
                            """,
                            (cid, target_str, lead_days, src_id, issued_at, tmax, tmin, pprob, wcode),
                        )
                        saved_domestic += 1
                except Exception as e:
                    errors.append(f"domestic:{cid}:{e}")

            # 2) 世界4数値予報モデル（未保存分のみ取得・保存し、既存封印値は上書きしない）
            missing_glob = [m for m in GLOBAL_MODELS if m not in existing_live]
            preserved_global += len(GLOBAL_MODELS) - len(missing_glob)
            if missing_glob:
                try:
                    om_url = (
                        "https://api.open-meteo.com/v1/forecast"
                        f"?latitude={city['lat']}&longitude={city['lon']}"
                        "&daily=temperature_2m_max,temperature_2m_min,precipitation_sum,"
                        "precipitation_probability_max,weather_code,wind_speed_10m_max,"
                        "wind_direction_10m_dominant,relative_humidity_2m_mean,pressure_msl_mean"
                        f"&models={','.join(GLOBAL_MODELS)}"
                        "&wind_speed_unit=ms&timezone=Asia%2FTokyo&forecast_days=3"
                    )
                    om = _get_json(om_url, timeout=20)
                    daily = om.get("daily") or {}
                    dates = daily.get("time") or []
                    if target_str not in dates:
                        raise ValueError(f"{target_str} not in {dates}")
                    idx = dates.index(target_str)

                    def pick(prefix, model):
                        arr = daily.get(f"{prefix}_{model}")
                        if arr is None and len(GLOBAL_MODELS) == 1:
                            arr = daily.get(prefix)
                        if not arr or idx >= len(arr):
                            return None
                        return _safe_float(arr[idx])

                    for model in missing_glob:
                        tmax = pick("temperature_2m_max", model)
                        tmin = pick("temperature_2m_min", model)
                        pmm = pick("precipitation_sum", model)
                        pprob = pick("precipitation_probability_max", model)
                        wcode_num = pick("weather_code", model)
                        ws = pick("wind_speed_10m_max", model)
                        wd = pick("wind_direction_10m_dominant", model)
                        hum = pick("relative_humidity_2m_mean", model)
                        pres = pick("pressure_msl_mean", model)
                        if tmax is None and tmin is None and pmm is None:
                            continue
                        conn.execute(
                            """
                            INSERT INTO forecast_snapshots
                            (city_id, target_date, lead_days, source_id, issued_at,
                             tmax, tmin, precip_prob, precip_mm, weather_code,
                             wind_speed, wind_dir, humidity, pressure, is_bootstrap)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                            ON CONFLICT(city_id, target_date, lead_days, source_id) DO UPDATE SET
                                issued_at=excluded.issued_at,
                                tmax=excluded.tmax,
                                tmin=excluded.tmin,
                                precip_prob=excluded.precip_prob,
                                precip_mm=excluded.precip_mm,
                                weather_code=excluded.weather_code,
                                wind_speed=excluded.wind_speed,
                                wind_dir=excluded.wind_dir,
                                humidity=excluded.humidity,
                                pressure=excluded.pressure,
                                is_bootstrap=0
                            WHERE forecast_snapshots.is_bootstrap = 1
                            """,
                            (
                                cid, target_str, lead_days, model, issued_at,
                                tmax, tmin, pprob, pmm,
                                str(int(wcode_num)) if wcode_num is not None else None,
                                ws, wd, hum, pres,
                            ),
                        )
                        saved_global += 1
                except Exception as e:
                    errors.append(f"global:{cid}:{e}")

            if missing_dom or missing_glob:
                time.sleep(0.35)

    return {
        "target_date": target_str,
        "lead_days": lead_days,
        "saved_domestic": saved_domestic,
        "preserved_domestic": preserved_domestic,
        "saved_global": saved_global,
        "preserved_global": preserved_global,
        "errors": errors,
    }


def _fetch_amedas_day(station_id: str, obs_date: datetime.date) -> dict | None:
    """気象庁アメダス公式 point JSON を1日分(00:10〜24:00 JST)正確に日次集計する。
    ※ 気象庁定義に従い、当日00:00の precipitation1h/sun1h は前日23:00-24:00分なので除外し、
      翌日00:00(next_ymd_00.json 内の next_ymd000000)を当日23:00-24:00分として算入する。
    ※ 欠損ガード: 10分観測(最大144件)の75%未満(108件未満)は気温を無効(None)、
      正時降水観測(最大24時間)が20時間未満は降水量を無効(None)とし、通信障害時の「雨なし0mm」誤学習を防ぐ。
    """
    ymd = obs_date.strftime("%Y%m%d")
    next_ymd = (obs_date + datetime.timedelta(days=1)).strftime("%Y%m%d")
    next_midnight = f"{next_ymd}000000"
    this_midnight = f"{ymd}000000"

    temps_by_ts: dict[str, float] = {}
    precip_by_ts: dict[str, float] = {}
    sun_by_ts: dict[str, float] = {}
    hum_by_ts: dict[str, float] = {}
    pres_by_ts: dict[str, float] = {}

    blocks = [(ymd, hh) for hh in ("00", "03", "06", "09", "12", "15", "18", "21")]
    blocks.append((next_ymd, "00"))

    for b_ymd, hh in blocks:
        url = f"https://www.jma.go.jp/bosai/amedas/data/point/{station_id}/{b_ymd}_{hh}.json"
        try:
            block = _get_json(url, timeout=12)
        except Exception:
            continue
        for ts, row in block.items():
            # 対象範囲: obs_date 00:10 〜 next_day 00:00 (24:00)
            is_in_day = (ts.startswith(ymd) and ts != this_midnight) or (ts == next_midnight)
            if not is_in_day:
                continue
            t = row.get("temp")
            if isinstance(t, list) and t[0] is not None:
                temps_by_ts[ts] = float(t[0])
            # precipitation1h / sun1h は正時 (:00) のみ (01:00..24:00 のちょうど24時間・重複除外)
            if ts[10:12] == "00":
                p = row.get("precipitation1h")
                if isinstance(p, list) and p[0] is not None:
                    precip_by_ts[ts] = float(p[0])
                s = row.get("sun1h")
                if isinstance(s, list) and s[0] is not None:
                    sun_by_ts[ts] = float(s[0])
            h = row.get("humidity")
            if isinstance(h, list) and h[0] is not None:
                hum_by_ts[ts] = float(h[0])
            pr = row.get("normalPressure")
            if isinstance(pr, list) and pr[0] is not None:
                pres_by_ts[ts] = float(pr[0])

    temps = list(temps_by_ts.values())
    precip_1h = list(precip_by_ts.values())
    sun_1h = list(sun_by_ts.values())
    hum = list(hum_by_ts.values())
    pres = list(pres_by_ts.values())

    # 欠損チェック:
    # - 気温: 144点中 75%以上（108件以上）で有効
    # - 降水: 24時間すべて揃えば確定。欠測がある場合は「すでに合計1.0mm以上なら雨(1)確定、1.0mm未満なら欠測(None)で雨なしと断定しない」
    has_valid_temp = len(temps) >= 108
    has_full_precip = len(precip_1h) >= 24
    raw_psum = round(sum(precip_1h), 1) if precip_1h else None

    if has_full_precip and raw_psum is not None:
        psum = raw_psum
        rain_1mm = 1 if psum >= 1.0 else 0
    elif raw_psum is not None and raw_psum >= 1.0:
        # 欠測時間があってもすでに1mm以上降っているなら「雨あり」だけは確定（総降水量は過小になるため None）
        psum = None
        rain_1mm = 1
    else:
        psum = None
        rain_1mm = None

    if not has_valid_temp and rain_1mm is None:
        return None

    return {
        "obs_tmax": round(max(temps), 1) if has_valid_temp else None,
        "obs_tmin": round(min(temps), 1) if has_valid_temp else None,
        "obs_precip_sum": psum,
        "obs_rain_1mm": rain_1mm,
        "obs_sun_hours": round(sum(sun_1h), 2) if len(sun_1h) >= 18 else None,
        "obs_humidity": round(sum(hum) / len(hum), 1) if len(hum) >= 108 else None,
        "obs_pressure": round(sum(pres) / len(pres), 1) if len(pres) >= 108 else None,
    }


def collect_amedas_for_date(obs_date: datetime.date, db_path: str = DB_PATH) -> dict:
    obs_str = obs_date.isoformat()
    now_str = datetime.datetime.now(JST).isoformat(timespec="seconds")
    saved = 0
    errors = []

    with get_conn(db_path) as conn:
        for city in CITIES:
            try:
                rec = _fetch_amedas_day(city["station_id"], obs_date)
                if not rec:
                    continue
                if city.get("fallback_station") and (rec["obs_pressure"] is None or rec["obs_humidity"] is None):
                    fb = _fetch_amedas_day(city["fallback_station"], obs_date)
                    if fb:
                        if rec["obs_humidity"] is None:
                            rec["obs_humidity"] = fb["obs_humidity"]
                        if rec["obs_pressure"] is None:
                            rec["obs_pressure"] = fb["obs_pressure"]
                        if rec["obs_sun_hours"] is None:
                            rec["obs_sun_hours"] = fb["obs_sun_hours"]

                conn.execute(
                    """
                    INSERT INTO amedas_observations
                    (city_id, obs_date, station_id, obs_tmax, obs_tmin, obs_precip_sum,
                     obs_rain_1mm, obs_sun_hours, obs_humidity, obs_pressure, source_kind, fetched_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'amedas_point', ?)
                    ON CONFLICT(city_id, obs_date) DO UPDATE SET
                        station_id=excluded.station_id,
                        obs_tmax=excluded.obs_tmax,
                        obs_tmin=excluded.obs_tmin,
                        obs_precip_sum=excluded.obs_precip_sum,
                        obs_rain_1mm=excluded.obs_rain_1mm,
                        obs_sun_hours=excluded.obs_sun_hours,
                        obs_humidity=excluded.obs_humidity,
                        obs_pressure=excluded.obs_pressure,
                        source_kind='amedas_point',
                        fetched_at=excluded.fetched_at
                    """,
                    (
                        city["id"], obs_str, city["station_id"],
                        rec["obs_tmax"], rec["obs_tmin"], rec["obs_precip_sum"],
                        rec["obs_rain_1mm"], rec["obs_sun_hours"],
                        rec["obs_humidity"], rec["obs_pressure"], now_str,
                    ),
                )
                saved += 1
            except Exception as e:
                errors.append(f"{city['id']}:{e}")
            time.sleep(0.2)

    score_res = score_date(obs_date, db_path=db_path)
    return {"obs_date": obs_str, "saved": saved, "errors": errors, "scored": score_res["scored"]}


def _source_rain_prob_01(precip_prob, precip_mm) -> float | None:
    """比較・Brier計算用に降水確率(0..1)へ正規化"""
    if precip_prob is not None:
        return max(0.0, min(1.0, float(precip_prob) / 100.0))
    if precip_mm is not None:
        # 数値予報モデルの降水量(mm) -> 1mm以上確率のシンプル事前変換
        mm = float(precip_mm)
        if mm >= 3.0:
            return 0.85
        if mm >= 1.0:
            return 0.65
        if mm >= 0.3:
            return 0.35
        return 0.10
    return None


def _is_valid_sealed_timestamp(issued_at: str | None, target_date: str, lead_days: int) -> bool:
    """事後予測・リーク混入を防ぐため、発表日時と予報対象日の整合性を厳密検証する。
    - lead_days=1: 必ず対象日の前日以前(issued_date < target_date)に発表されていること
    - lead_days=0: 対象日当日の午前(09:00 JST)以前または前日以前に発表されていること
    """
    if not issued_at or len(issued_at) < 10:
        return False
    issued_date = issued_at[:10]
    if lead_days >= 1:
        return issued_date < target_date
    if issued_date < target_date:
        return True
    if issued_date == target_date:
        hm = issued_at[11:16] if len(issued_at) >= 16 else "23:59"
        return hm <= "09:00"
    return False


def score_date(obs_date: datetime.date, db_path: str = DB_PATH) -> dict:
    """指定日のアメダス実測値を使って、全ソース＋独自AIを横並びで採点する。
    ※ 重要: 事後予測（対象日以降に生成された予測）は実運用 daily_scores から厳格に除外する。
    """
    obs_str = obs_date.isoformat()
    scored = 0
    with get_conn(db_path) as conn:
        obs_rows = conn.execute(
            "SELECT * FROM amedas_observations WHERE obs_date = ?", (obs_str,)
        ).fetchall()
        obs_map = {r["city_id"]: r for r in obs_rows}

        for cid, obs in obs_map.items():
            y_tmax = obs["obs_tmax"]
            y_tmin = obs["obs_tmin"]
            y_rain = obs["obs_rain_1mm"]

            # 1) 7ソース（is_bootstrap=0 は実運用 daily_scores、is_bootstrap=1 は backtest_scores へ完全分離）
            snaps = conn.execute(
                "SELECT * FROM forecast_snapshots WHERE city_id = ? AND target_date = ?",
                (cid, obs_str),
            ).fetchall()
            for s in snaps:
                if not s["is_bootstrap"] and not _is_valid_sealed_timestamp(s["issued_at"], obs_str, s["lead_days"]):
                    continue
                ae_max = round(abs(s["tmax"] - y_tmax), 3) if (s["tmax"] is not None and y_tmax is not None) else None
                ae_min = round(abs(s["tmin"] - y_tmin), 3) if (s["tmin"] is not None and y_tmin is not None) else None
                p = _source_rain_prob_01(s["precip_prob"], s["precip_mm"])
                hit = None
                brier = None
                if p is not None and y_rain is not None:
                    pred_bin = 1 if p >= 0.5 else 0
                    hit = 1 if pred_bin == int(y_rain) else 0
                    brier = round((p - float(y_rain)) ** 2, 4)

                # 重要度S2: 全指標が null の無意味な採点行は作らない
                if ae_max is None and ae_min is None and hit is None and brier is None:
                    continue

                tbl = "backtest_scores" if s["is_bootstrap"] else "daily_scores"
                conn.execute(
                    f"""
                    INSERT INTO {tbl}
                    (city_id, target_date, lead_days, source_id, abs_err_tmax, abs_err_tmin,
                     rain_pred_prob, rain_hit, brier_score)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(city_id, target_date, lead_days, source_id) DO UPDATE SET
                        abs_err_tmax=excluded.abs_err_tmax,
                        abs_err_tmin=excluded.abs_err_tmin,
                        rain_pred_prob=excluded.rain_pred_prob,
                        rain_hit=excluded.rain_hit,
                        brier_score=excluded.brier_score
                    """,
                    (cid, obs_str, s["lead_days"], s["source_id"], ae_max, ae_min, p, hit, brier),
                )
                scored += 1

            # 2) 独自AI (ai_blend) — 発表時刻・対象日・モデルバージョンを検証し、事後予測を除外
            preds = conn.execute(
                "SELECT * FROM ai_predictions WHERE city_id = ? AND target_date = ?",
                (cid, obs_str),
            ).fetchall()
            for pr in preds:
                if not _is_valid_sealed_timestamp(pr["generated_at"], obs_str, pr["lead_days"]):
                    continue
                if not pr["model_version_ids_json"] or pr["model_version_ids_json"] == "{}":
                    continue
                ae_max = round(abs(pr["pred_tmax"] - y_tmax), 3) if (pr["pred_tmax"] is not None and y_tmax is not None) else None
                ae_min = round(abs(pr["pred_tmin"] - y_tmin), 3) if (pr["pred_tmin"] is not None and y_tmin is not None) else None
                p = (pr["pred_rain_prob"] / 100.0) if pr["pred_rain_prob"] is not None else None
                hit = None
                brier = None
                if p is not None and y_rain is not None:
                    hit = 1 if (1 if p >= 0.5 else 0) == int(y_rain) else 0
                    brier = round((p - float(y_rain)) ** 2, 4)
                if ae_max is None and ae_min is None and hit is None and brier is None:
                    continue
                conn.execute(
                    """
                    INSERT INTO daily_scores
                    (city_id, target_date, lead_days, source_id, abs_err_tmax, abs_err_tmin,
                     rain_pred_prob, rain_hit, brier_score)
                    VALUES (?, ?, ?, 'ai_blend', ?, ?, ?, ?, ?)
                    ON CONFLICT(city_id, target_date, lead_days, source_id) DO UPDATE SET
                        abs_err_tmax=excluded.abs_err_tmax,
                        abs_err_tmin=excluded.abs_err_tmin,
                        rain_pred_prob=excluded.rain_pred_prob,
                        rain_hit=excluded.rain_hit,
                        brier_score=excluded.brier_score
                    """,
                    (cid, obs_str, pr["lead_days"], ae_max, ae_min, p, hit, brier),
                )
                scored += 1

    return {"obs_date": obs_str, "scored": scored}


def sanitize_invalid_live_records(db_path: str = DB_PATH) -> dict:
    """重要度S4: 発表時刻ルール(_is_valid_sealed_timestamp)に違反する旧実運用データを隔離する。
    - daily_scores: 遅延・事後発表の採点結果を quarantined_scores へ退避し削除
    - forecast_snapshots (is_bootstrap=0): 遅延・事後発表のスナップショットを quarantined_snapshots へ退避し削除
    - ai_predictions: 遅延・事後発表のAI予報を ai_prediction_revisions へ退避し削除
    """
    now_str = datetime.datetime.now(JST).isoformat(timespec="seconds")
    q_scores = 0
    q_snaps = 0
    q_preds = 0

    with get_conn(db_path) as conn:
        before = {
            "daily_scores": conn.execute("SELECT COUNT(*) FROM daily_scores").fetchone()[0],
            "live_snapshots": conn.execute("SELECT COUNT(*) FROM forecast_snapshots WHERE is_bootstrap = 0").fetchone()[0],
            "ai_predictions": conn.execute("SELECT COUNT(*) FROM ai_predictions").fetchone()[0],
        }

        # 1) daily_scores の検証
        scores = conn.execute("SELECT * FROM daily_scores").fetchall()
        for sc in scores:
            issued_at = None
            reason = None
            if sc["source_id"] == "ai_blend":
                ap = conn.execute(
                    "SELECT generated_at, model_version_ids_json FROM ai_predictions WHERE city_id=? AND target_date=? AND lead_days=?",
                    (sc["city_id"], sc["target_date"], sc["lead_days"]),
                ).fetchone()
                if not ap:
                    reason = "missing_ai_prediction"
                elif not _is_valid_sealed_timestamp(ap["generated_at"], sc["target_date"], sc["lead_days"]):
                    issued_at = ap["generated_at"]
                    reason = f"invalid_ai_timestamp:{ap['generated_at']}"
                elif not ap["model_version_ids_json"] or ap["model_version_ids_json"] == "{}":
                    issued_at = ap["generated_at"]
                    reason = "empty_model_version_ids"
            else:
                fs = conn.execute(
                    "SELECT issued_at, is_bootstrap FROM forecast_snapshots WHERE city_id=? AND target_date=? AND lead_days=? AND source_id=?",
                    (sc["city_id"], sc["target_date"], sc["lead_days"], sc["source_id"]),
                ).fetchone()
                if not fs:
                    reason = "missing_snapshot"
                elif fs["is_bootstrap"]:
                    issued_at = fs["issued_at"]
                    reason = "bootstrap_in_daily_scores"
                elif not _is_valid_sealed_timestamp(fs["issued_at"], sc["target_date"], sc["lead_days"]):
                    issued_at = fs["issued_at"]
                    reason = f"invalid_snap_timestamp:{fs['issued_at']}"

            if reason:
                conn.execute(
                    """
                    INSERT INTO quarantined_scores
                    (city_id, target_date, lead_days, source_id, abs_err_tmax, abs_err_tmin,
                     rain_pred_prob, rain_hit, brier_score, issued_at, reason, quarantined_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        sc["city_id"], sc["target_date"], sc["lead_days"], sc["source_id"],
                        sc["abs_err_tmax"], sc["abs_err_tmin"], sc["rain_pred_prob"],
                        sc["rain_hit"], sc["brier_score"], issued_at, reason, now_str,
                    ),
                )
                conn.execute(
                    "DELETE FROM daily_scores WHERE city_id=? AND target_date=? AND lead_days=? AND source_id=?",
                    (sc["city_id"], sc["target_date"], sc["lead_days"], sc["source_id"]),
                )
                q_scores += 1

        # 2) forecast_snapshots (is_bootstrap=0) の検証
        live_snaps = conn.execute("SELECT * FROM forecast_snapshots WHERE is_bootstrap = 0").fetchall()
        for s in live_snaps:
            if not _is_valid_sealed_timestamp(s["issued_at"], s["target_date"], s["lead_days"]):
                conn.execute(
                    """
                    INSERT INTO quarantined_snapshots
                    (city_id, target_date, lead_days, source_id, issued_at,
                     tmax, tmin, precip_prob, precip_mm, reason, quarantined_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        s["city_id"], s["target_date"], s["lead_days"], s["source_id"], s["issued_at"],
                        s["tmax"], s["tmin"], s["precip_prob"], s["precip_mm"],
                        f"invalid_live_timestamp:{s['issued_at']}", now_str,
                    ),
                )
                conn.execute("DELETE FROM forecast_snapshots WHERE id = ?", (s["id"],))
                q_snaps += 1

        # 3) ai_predictions の検証
        preds = conn.execute("SELECT * FROM ai_predictions").fetchall()
        for pr in preds:
            if not _is_valid_sealed_timestamp(pr["generated_at"], pr["target_date"], pr["lead_days"]):
                conn.execute(
                    """
                    INSERT INTO ai_prediction_revisions
                    (city_id, target_date, lead_days, model_version_ids_json,
                     pred_tmax, pred_tmax_err, pred_tmin, pred_tmin_err,
                     pred_rain_prob, confidence, weights_json, stage, generated_at, note)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        pr["city_id"], pr["target_date"], pr["lead_days"], pr["model_version_ids_json"],
                        pr["pred_tmax"], pr["pred_tmax_err"], pr["pred_tmin"], pr["pred_tmin_err"],
                        pr["pred_rain_prob"], pr["confidence"], pr["weights_json"], pr["stage"],
                        pr["generated_at"], f"quarantined_invalid_timestamp:{now_str}",
                    ),
                )
                conn.execute(
                    "DELETE FROM ai_predictions WHERE city_id=? AND target_date=? AND lead_days=?",
                    (pr["city_id"], pr["target_date"], pr["lead_days"]),
                )
                q_preds += 1

        after = {
            "daily_scores": conn.execute("SELECT COUNT(*) FROM daily_scores").fetchone()[0],
            "live_snapshots": conn.execute("SELECT COUNT(*) FROM forecast_snapshots WHERE is_bootstrap = 0").fetchone()[0],
            "ai_predictions": conn.execute("SELECT COUNT(*) FROM ai_predictions").fetchone()[0],
        }

    return {
        "before": before,
        "after": after,
        "quarantined_scores": q_scores,
        "quarantined_snapshots": q_snaps,
        "quarantined_predictions": q_preds,
    }


def _parse_jma_cell_num(s: str) -> float | None:
    s = re.sub(r"<[^>]+>", "", s).replace(")", "").replace("]", "").replace("#", "").replace("*", "").strip()
    if not s or s in ("--", "×", "///"):
        return None
    m = re.search(r"-?\d+(?:\.\d+)?", s)
    return float(m.group(0)) if m else None


def _fetch_jma_daily_s1_month(prec_no: str, block_no: str, year: int, month: int) -> list[dict]:
    url = (
        f"https://www.data.jma.go.jp/stats/etrn/view/daily_s1.php"
        f"?prec_no={prec_no}&block_no={block_no}&year={year}&month={month}&day=&view="
    )
    html = _get_text(url, timeout=20)
    rows = re.findall(r'<tr class="mtx"[^>]*>(.*?)</tr>', html, re.S)
    out = []
    for r in rows:
        cols = re.findall(r"<td[^>]*>(.*?)</td>", r, re.S)
        if len(cols) < 17:
            continue
        day_num = _parse_jma_cell_num(cols[0])
        if day_num is None or not (1 <= int(day_num) <= 31):
            continue
        try:
            d = datetime.date(year, month, int(day_num))
        except ValueError:
            continue
        precip_raw = re.sub(r"<[^>]+>", "", cols[3]).strip()
        if precip_raw in ("--", ""):
            precip_sum = 0.0
        else:
            val = _parse_jma_cell_num(cols[3])
            precip_sum = val if val is not None else 0.0
        tmax = _parse_jma_cell_num(cols[7])
        tmin = _parse_jma_cell_num(cols[8])
        hum = _parse_jma_cell_num(cols[9])
        pres = _parse_jma_cell_num(cols[2])
        sun = _parse_jma_cell_num(cols[16])
        if tmax is None and tmin is None:
            continue
        out.append({
            "obs_date": d.isoformat(),
            "obs_tmax": tmax,
            "obs_tmin": tmin,
            "obs_precip_sum": round(precip_sum, 1),
            "obs_rain_1mm": 1 if precip_sum >= 1.0 else 0,
            "obs_sun_hours": sun,
            "obs_humidity": hum,
            "obs_pressure": pres,
        })
    return out


def bootstrap_history(
    days: int = 365,
    city_ids: list[str] | None = None,
    chunk_days: int = 30,
    skip_s1: bool = False,
    db_path: str = DB_PATH,
) -> dict:
    """初日v1ブートストラップ:
    - 正解データ: 気象庁公式 daily_s1.php（ERA5再解析の身内びいきを完全回避！）
    - 過去予報: Open-Meteo previous-runs-api（世界4モデルの当日ラン lead=0 と前日ラン lead=1 を30日分割＋指数バックオフ再試行で取得）
    """
    today = datetime.datetime.now(JST).date()
    start_date = today - datetime.timedelta(days=days)
    end_date = today - datetime.timedelta(days=1)
    now_str = datetime.datetime.now(JST).isoformat(timespec="seconds")

    target_cities = [c for c in CITIES if not city_ids or c["id"] in city_ids]
    months = []
    cur = datetime.date(start_date.year, start_date.month, 1)
    while cur <= end_date:
        months.append((cur.year, cur.month))
        if cur.month == 12:
            cur = datetime.date(cur.year + 1, 1, 1)
        else:
            cur = datetime.date(cur.year, cur.month + 1, 1)

    total_obs = 0
    total_snaps = 0
    errors = []

    with get_conn(db_path) as conn:
        # 1) 気象庁公式観測値を月ごとにキャッシュ取得（大阪と尼崎は同じ気象台なので重複取得しない）
        if not skip_s1:
            s1_cache = {}
            for city in target_cities:
                key = (city["prec_no"], city["block_no"])
                if key not in s1_cache:
                    recs = []
                    for y, m in months:
                        try:
                            recs.extend(_fetch_jma_daily_s1_month(key[0], key[1], y, m))
                        except Exception as e:
                            errors.append(f"s1:{key}:{y}-{m}:{e}")
                        time.sleep(0.15)
                    s1_cache[key] = recs

                for rec in s1_cache[key]:
                    if not (start_date.isoformat() <= rec["obs_date"] <= end_date.isoformat()):
                        continue
                    conn.execute(
                        """
                        INSERT OR IGNORE INTO amedas_observations
                        (city_id, obs_date, station_id, obs_tmax, obs_tmin, obs_precip_sum,
                         obs_rain_1mm, obs_sun_hours, obs_humidity, obs_pressure, source_kind, fetched_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'jma_daily_s1', ?)
                        """,
                        (
                            city["id"], rec["obs_date"], f"s1_{city['block_no']}",
                            rec["obs_tmax"], rec["obs_tmin"], rec["obs_precip_sum"],
                            rec["obs_rain_1mm"], rec["obs_sun_hours"],
                            rec["obs_humidity"], rec["obs_pressure"], now_str,
                        ),
                    )
                    total_obs += 1

        # 2) Open-Meteo previous-runs-api（30日単位に分割＋タイムアウト自動再試行で安定取得）
        step = max(7, min(60, int(chunk_days)))
        chunks = []
        c_start = start_date
        while c_start <= end_date:
            c_end = min(end_date, c_start + datetime.timedelta(days=step - 1))
            chunks.append((c_start, c_end))
            c_start = c_end + datetime.timedelta(days=1)

        for city in target_cities:
            cid = city["id"]
            for cs, ce in chunks:
                url = (
                    "https://previous-runs-api.open-meteo.com/v1/forecast"
                    f"?latitude={city['lat']}&longitude={city['lon']}"
                    "&hourly=temperature_2m,precipitation,temperature_2m_previous_day1,precipitation_previous_day1"
                    f"&models={','.join(GLOBAL_MODELS)}"
                    f"&timezone=Asia%2FTokyo&start_date={cs.isoformat()}&end_date={ce.isoformat()}"
                )
                try:
                    data = _get_json_with_retry(url, timeout=35, retries=3, backoff=2.0)
                except Exception as e:
                    errors.append(f"prev:{cid}:{cs}:{e}")
                    continue

                hourly = data.get("hourly") or {}
                times = hourly.get("time") or []
                for model in GLOBAL_MODELS:
                    # lead_days=0 (当日ラン) と lead_days=1 (1日前ラン) を分離保存
                    lead_specs = (
                        (0, f"temperature_2m_{model}", f"precipitation_{model}"),
                        (1, f"temperature_2m_previous_day1_{model}", f"precipitation_previous_day1_{model}"),
                    )
                    for ld, t_key, p_key in lead_specs:
                        t_arr = hourly.get(t_key) or []
                        p_arr = hourly.get(p_key) or []
                        by_day_t = {}
                        by_day_p = {}
                        for i, ts in enumerate(times):
                            day_str = ts[:10]
                            if i < len(t_arr) and t_arr[i] is not None:
                                by_day_t.setdefault(day_str, []).append(float(t_arr[i]))
                            if i < len(p_arr) and p_arr[i] is not None:
                                by_day_p.setdefault(day_str, []).append(float(p_arr[i]))

                        for day_str in sorted(set(by_day_t) | set(by_day_p)):
                            ts_list = by_day_t.get(day_str) or []
                            ps_list = by_day_p.get(day_str) or []
                            # 重要度A(過去データ品質): 1時間分だけで日最高・最低・日降水量を確定させない
                            # 気温は24時間中18時間(75%)以上、降水量は24時間揃った日のみ有効とする
                            tmax = round(max(ts_list), 1) if len(ts_list) >= 18 else None
                            tmin = round(min(ts_list), 1) if len(ts_list) >= 18 else None
                            pmm = round(sum(ps_list), 1) if len(ps_list) >= 24 else None
                            if tmax is None and tmin is None and pmm is None:
                                continue
                            # is_bootstrap=1 の旧データのみ安全に更新（実運用 is_bootstrap=0 は絶対に上書きしない）
                            conn.execute(
                                """
                                INSERT INTO forecast_snapshots
                                (city_id, target_date, lead_days, source_id, issued_at,
                                 tmax, tmin, precip_mm, is_bootstrap)
                                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1)
                                ON CONFLICT(city_id, target_date, lead_days, source_id) DO UPDATE SET
                                    issued_at=excluded.issued_at,
                                    tmax=excluded.tmax,
                                    tmin=excluded.tmin,
                                    precip_mm=excluded.precip_mm
                                WHERE forecast_snapshots.is_bootstrap = 1
                                """,
                                (cid, day_str, ld, model, f"{day_str}T00:00:00+09:00", tmax, tmin, pmm),
                            )
                            total_snaps += 1
                time.sleep(0.35)

    # 3) 直近10日分を公式アメダス point JSON で上書きして最新化（部分都市修復時はスキップ可）
    if not skip_s1:
        for d_ago in range(1, 10):
            obs_d = today - datetime.timedelta(days=d_ago)
            collect_amedas_for_date(obs_d, db_path=db_path)

    # 4) 都市別・モデル別・lead別の項目別有効データ率＆欠損率レポートを算出
    missing_report = {}
    with get_conn(db_path) as conn:
        for city in target_cities:
            cid = city["id"]
            c_rep = {}
            for model in GLOBAL_MODELS:
                for ld in (0, 1):
                    row = conn.execute(
                        """
                        SELECT COUNT(*) AS n_rows,
                               COUNT(tmax) AS n_tmax,
                               COUNT(tmin) AS n_tmin,
                               COUNT(precip_mm) AS n_precip
                        FROM forecast_snapshots
                        WHERE city_id=? AND source_id=? AND lead_days=? AND target_date BETWEEN ? AND ?
                        """,
                        (cid, model, ld, start_date.isoformat(), end_date.isoformat()),
                    ).fetchone()
                    denom = max(1, days)
                    cnt = int(row["n_rows"])
                    c_rep[f"{model}_lead{ld}"] = {
                        "rows": cnt,
                        "missingPct": round(max(0.0, 1.0 - (cnt / denom)) * 100.0, 1),
                        "tmaxValidPct": round(min(1.0, int(row["n_tmax"]) / denom) * 100.0, 1),
                        "tminValidPct": round(min(1.0, int(row["n_tmin"]) / denom) * 100.0, 1),
                        "precipValidPct": round(min(1.0, int(row["n_precip"]) / denom) * 100.0, 1),
                    }
            missing_report[cid] = c_rep

    return {
        "cities": len(target_cities),
        "days": days,
        "chunk_days": step,
        "total_obs_rows": total_obs,
        "total_snap_rows": total_snaps,
        "errors": errors[:30],
        "missing_report": missing_report,
    }
