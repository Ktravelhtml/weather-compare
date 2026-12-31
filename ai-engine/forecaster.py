import datetime
import json
import math
import os
import pickle
import threading
import time
import urllib.request
from zoneinfo import ZoneInfo

import numpy as np

from collector import _max_precip_prob, _pick_day_entry, _safe_float
from config import CITIES, CITY_BY_ID, DB_PATH, DOMESTIC_SOURCES, GLOBAL_MODELS, SOURCE_LABELS, WEATHER_API_BASE
from db import get_conn
from trainer import predict_day_from_smap

JST = ZoneInfo("Asia/Tokyo")
UA = "SoraKurabeAI/1.0 (+https://github.com/Ktravelhtml/weather-compare)"

DIRS16 = [
    "北", "北北東", "北東", "東北東", "東", "東南東", "南東", "南南東",
    "南", "南南西", "南西", "西南西", "西", "西北西", "北西", "北北西",
]

_CACHE_TTL = 600.0  # 10分キャッシュ（緯度経度0.02°グリッド）
_DOM_CACHE_TTL = 300.0  # 国内3サイト5分キャッシュ
_cache_lock = threading.Lock()
_om_cache: dict[tuple[float, float], tuple[float, dict]] = {}
_dom_cache: dict[str, tuple[float, dict]] = {}


def _haversine_km(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6371.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(min(1.0, math.sqrt(a)))


def find_nearest_city(lat: float | None, lon: float | None, city_id: str | None = None) -> tuple[dict, float]:
    if city_id and city_id in CITY_BY_ID:
        c = CITY_BY_ID[city_id]
        dist = _haversine_km(lat, lon, c["lat"], c["lon"]) if (lat is not None and lon is not None) else 0.0
        return c, round(dist, 1)
    if lat is None or lon is None:
        return CITY_BY_ID["amagasaki"], 0.0
    best = min(CITIES, key=lambda c: _haversine_km(lat, lon, c["lat"], c["lon"]))
    return best, round(_haversine_km(lat, lon, best["lat"], best["lon"]), 1)


def _wmo_to_ja(code: int | None) -> str:
    if code is None:
        return "くもり"
    c = int(code)
    if c == 0:
        return "晴れ"
    if c in (1, 2):
        return "晴時々曇"
    if c == 3:
        return "くもり"
    if c in (45, 48):
        return "霧"
    if c in (51, 53, 55, 56, 57):
        return "小雨"
    if c in (61, 63, 80, 81):
        return "雨"
    if c in (65, 66, 67, 82):
        return "大雨"
    if c in (71, 73, 75, 77, 85, 86):
        return "雪"
    if c in (95, 96, 99):
        return "雷雨"
    return "くもり"


def _deg_to_dir16(deg: float | None) -> str | None:
    if deg is None:
        return None
    idx = int(((float(deg) % 360.0) + 11.25) // 22.5) % 16
    return DIRS16[idx]


def _fetch_open_meteo_ensemble(lat: float, lon: float) -> dict:
    key = (round(lat, 2), round(lon, 2))
    now = time.time()
    with _cache_lock:
        hit = _om_cache.get(key)
        if hit and now - hit[0] < _CACHE_TTL:
            return hit[1]

    url = (
        "https://api.open-meteo.com/v1/forecast"
        f"?latitude={lat:.4f}&longitude={lon:.4f}"
        "&hourly=temperature_2m,precipitation,precipitation_probability,weather_code,"
        "wind_speed_10m,wind_direction_10m,relative_humidity_2m,pressure_msl"
        "&daily=temperature_2m_max,temperature_2m_min,precipitation_sum,"
        "precipitation_probability_max,weather_code,wind_speed_10m_max,wind_direction_10m_dominant"
        f"&models={','.join(GLOBAL_MODELS)}"
        "&wind_speed_unit=ms&timezone=Asia%2FTokyo&forecast_days=10"
    )
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=15) as r:
        data = json.loads(r.read().decode("utf-8"))

    with _cache_lock:
        if len(_om_cache) > 500:
            oldest_k = min(_om_cache, key=lambda k: _om_cache[k][0])
            _om_cache.pop(oldest_k, None)
        _om_cache[key] = (now, data)
    return data


def _fetch_domestic_smap(city_id: str, today: datetime.date) -> dict[str, dict]:
    """国内3社（weathernews / yahoo / tenki）の当日・翌日予報を weather-compare から取得し、
    date_str -> {source_id: {tmax, tmin, precip_prob, weather_code}} 形式で返す。
    ※ V2/V3 でリアルタイムの国内3社予報を AI 予測に直接入力するために使用。
    """
    now = time.time()
    with _cache_lock:
        hit = _dom_cache.get(city_id)
        if hit and now - hit[0] < _DOM_CACHE_TTL:
            payload = hit[1]
        else:
            payload = None

    if payload is None:
        base_url = os.environ.get("WEATHER_API_BASE", WEATHER_API_BASE).rstrip("/")
        url = f"{base_url}/api/weather?city={city_id}"
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=6) as r:
                payload = json.loads(r.read().decode("utf-8"))
            with _cache_lock:
                _dom_cache[city_id] = (now, payload)
        except Exception:
            return {}

    sources = payload.get("sources") or {}
    out: dict[str, dict] = {}
    for ld in (0, 1):
        td = today + datetime.timedelta(days=ld)
        td_str = td.isoformat()
        for src_id in DOMESTIC_SOURCES:
            sdata = sources.get(src_id) or {}
            if not sdata.get("ok"):
                continue
            day = _pick_day_entry(sdata.get("days") or [], td, ld)
            if not day:
                continue
            out.setdefault(td_str, {})[src_id] = {
                "tmax": _safe_float(day.get("high")),
                "tmin": _safe_float(day.get("low")),
                "precip_prob": _max_precip_prob(day.get("precip")),
                "precip_mm": None,
                "weather_code": day.get("weather") or None,
            }
    return out


def _weighted_avg(vals: dict[str, float], weights: dict[str, float]) -> float | None:
    if not vals:
        return None
    wsum = 0.0
    vsum = 0.0
    for k, v in vals.items():
        w = max(0.01, float(weights.get(k, 1.0 / len(vals))))
        wsum += w
        vsum += w * v
    return vsum / wsum if wsum > 0 else float(np.mean(list(vals.values())))


def _weighted_circular_deg(vals: dict[str, float], weights: dict[str, float]) -> float | None:
    if not vals:
        return None
    sx = 0.0
    sy = 0.0
    for k, deg in vals.items():
        w = max(0.01, float(weights.get(k, 1.0 / len(vals))))
        rad = math.radians(deg)
        sx += w * math.sin(rad)
        sy += w * math.cos(rad)
    if abs(sx) < 1e-6 and abs(sy) < 1e-6:
        return None
    return (math.degrees(math.atan2(sx, sy)) + 360.0) % 360.0


def _weighted_weather_ja(codes: dict[str, int], weights: dict[str, float], rain_mm: float = 0.0, pop: int = 0) -> str:
    if not codes:
        return "雨" if rain_mm >= 0.5 else "くもり"
    bucket_w: dict[str, float] = {}
    for k, c in codes.items():
        ja = _wmo_to_ja(c)
        w = max(0.05, float(weights.get(k, 0.25)))
        bucket_w[ja] = bucket_w.get(ja, 0.0) + w
    best = max(bucket_w.items(), key=lambda kv: kv[1])[0]
    if rain_mm >= 3.0 and "雨" not in best and "雪" not in best:
        return "大雨"
    if rain_mm >= 0.5 and "雨" not in best and "雪" not in best:
        return "雨"
    if pop >= 60 and best == "晴れ":
        return "晴時々雨"
    return best


def _load_active_models(conn, city_id: str) -> dict[tuple[int, str], dict]:
    rows = conn.execute(
        "SELECT * FROM model_versions WHERE city_id = ? AND is_active = 1",
        (city_id,),
    ).fetchall()
    out = {}
    for r in rows:
        try:
            art = pickle.loads(r["artifact_blob"])
        except Exception:
            art = None
        out[(int(r["lead_days"]), r["target"])] = {
            "id": r["id"],
            "stage": r["stage"],
            "features": json.loads(r["features_json"] or "[]"),
            "weights": json.loads(r["weights_json"] or "{}"),
            "valMae": r["val_mae"],
            "valBrier": r["val_brier"],
            "trainSamples": r["train_samples"],
            "valSamples": r["val_samples"],
            "trainedAt": r["trained_at"],
            "artifact": art,
        }
    return out


def _query_ranking(conn, table: str, city_id: str, lead_days: int, since: str) -> list[dict]:
    rows = conn.execute(
        f"""
        SELECT source_id, COUNT(*) as n_days,
               AVG(abs_err_tmax) as mae_tmax, AVG(abs_err_tmin) as mae_tmin,
               AVG(rain_hit) as rain_hit_rate, AVG(brier_score) as avg_brier
        FROM {table}
        WHERE city_id = ? AND lead_days = ? AND target_date >= ?
        GROUP BY source_id
        """,
        (city_id, lead_days, since),
    ).fetchall()
    ranking = []
    for r in rows:
        sid = r["source_id"]
        ranking.append({
            "sourceId": sid,
            "label": SOURCE_LABELS.get(sid, sid),
            "sampleDays": r["n_days"],
            "maeTmax": round(r["mae_tmax"], 2) if r["mae_tmax"] is not None else None,
            "maeTmin": round(r["mae_tmin"], 2) if r["mae_tmin"] is not None else None,
            "rainHitRate": round(r["rain_hit_rate"] * 100.0, 1) if r["rain_hit_rate"] is not None else None,
            "brierScore": round(r["avg_brier"], 4) if r["avg_brier"] is not None else None,
        })
    # 0.00℃ が不利にならないよう明示的に None 判定でソート
    ranking.sort(key=lambda x: (x["maeTmax"] is None, 99.0 if x["maeTmax"] is None else x["maeTmax"]))
    return ranking


def _pick_arr(container: dict, prefix: str, model: str):
    arr = container.get(f"{prefix}_{model}")
    if arr is None and len(GLOBAL_MODELS) == 1:
        arr = container.get(prefix)
    return arr or []


def _combine_6h_pop(hourly_pops: list[float]) -> int:
    """6時間内の1時間ごと確率から、極端な過大・過小を避けた6時間降水確率(10%刻み)を算出。"""
    if not hourly_pops:
        return 0
    max_p = max(hourly_pops)
    # 1時間ごと確率は時間相関が強いため、完全独立和(1 - prod(1-p))とmaxの穏当ブレンド
    p_none = 1.0
    for p in hourly_pops:
        p_none *= (1.0 - max(0.0, min(1.0, p / 100.0)) * 0.45)
    corr_union = (1.0 - p_none) * 100.0
    val = max(max_p, min(100.0, corr_union))
    return int(round(max(0.0, min(100.0, val)) / 10.0) * 10)


def build_ai_full(lat: float | None, lon: float | None, city_id: str | None = None, db_path: str = DB_PATH) -> dict:
    """任意の日本の緯度経度に対して、最寄り学習都市のActiveモデルと重みを使い
    4社目（SoraKurabe Blend AI）の overview / hourly(48h) / weekly(10d) / scoreboard を一括生成する。
    ※ 採点用(trainer.py)と完全同一の predict_day_from_smap() を使用し、
       最寄り学習都市圏(50km以内)では国内3社のリアルタイム予報も直接入力する。
    """
    nearest, dist_km = find_nearest_city(lat, lon, city_id)
    use_lat = float(lat) if lat is not None else float(nearest["lat"])
    use_lon = float(lon) if lon is not None else float(nearest["lon"])

    now_jst = datetime.datetime.now(JST)
    today_date = now_jst.date()
    today_str = today_date.isoformat()
    tomorrow_str = (today_date + datetime.timedelta(days=1)).isoformat()

    om = _fetch_open_meteo_ensemble(use_lat, use_lon)
    hourly_raw = om.get("hourly") or {}
    daily_raw = om.get("daily") or {}

    # 学習都市圏内(50km以内)は国内3社の最新予報も取得して V2/V3 入力に統合
    domestic_by_date = _fetch_domestic_smap(nearest["id"], today_date) if dist_km <= 50.0 else {}

    with get_conn(db_path) as conn:
        models = _load_active_models(conn, nearest["id"])
        since = (today_date - datetime.timedelta(days=30)).isoformat()
        live_ranking = _query_ranking(conn, "daily_scores", nearest["id"], 1, since)
        backtest_ranking = _query_ranking(conn, "backtest_scores", nearest["id"], 1, since)
        obs_count = conn.execute(
            "SELECT COUNT(*) FROM amedas_observations WHERE city_id = ?", (nearest["id"],)
        ).fetchone()[0]
        dom_days = conn.execute(
            "SELECT COUNT(DISTINCT target_date) FROM forecast_snapshots WHERE city_id = ? AND is_bootstrap = 0 AND source_id IN ('weathernews','yahoo','tenki')",
            (nearest["id"],),
        ).fetchone()[0]
        live_ai_days = conn.execute(
            "SELECT COUNT(*) FROM daily_scores WHERE city_id = ? AND lead_days = 1 AND source_id = 'ai_blend' AND target_date >= ?",
            (nearest["id"], since),
        ).fetchone()[0]

    # 代表重み・学習サンプル数
    m0_by_t = {t: models.get((0, t)) or models.get((1, t)) for t in ("tmax", "tmin", "rain")}
    m1_by_t = {t: models.get((1, t)) or models.get((0, t)) for t in ("tmax", "tmin", "rain")}

    m0_tmax = m0_by_t.get("tmax")
    m0_tmin = m0_by_t.get("tmin")
    m0_rain = m0_by_t.get("rain")

    w_tmax = (m0_tmax or {}).get("weights") or {m: 0.25 for m in GLOBAL_MODELS}
    w_tmin = (m0_tmin or {}).get("weights") or {m: 0.25 for m in GLOBAL_MODELS}
    w_rain = (m0_rain or {}).get("weights") or {m: 0.25 for m in GLOBAL_MODELS}
    w_temp = {m: 0.5 * (w_tmax.get(m, 0.25) + w_tmin.get(m, 0.25)) for m in GLOBAL_MODELS}
    stage = (m0_tmax or {}).get("stage", "v1")
    train_samples = int((m0_tmax or {}).get("trainSamples") or 0)

    # 1) Daily（今日・明日 + 週間最大10日）を共通関数 predict_day_from_smap() で構築
    d_dates = daily_raw.get("time") or []
    weekly_out = []
    daily_bias_by_date: dict[str, float] = {}
    overview_days = []
    today_spread = None
    today_confidence = "medium"
    today_tmax_err = None
    today_tmin_err = None

    for i, d_str in enumerate(d_dates):
        smap = {}
        tmax_vals, tmin_vals, pmm_vals, pop_vals, wcode_vals, ws_vals, wd_vals = {}, {}, {}, {}, {}, {}, {}
        for gm in GLOBAL_MODELS:
            arr_max = _pick_arr(daily_raw, "temperature_2m_max", gm)
            arr_min = _pick_arr(daily_raw, "temperature_2m_min", gm)
            arr_pmm = _pick_arr(daily_raw, "precipitation_sum", gm)
            arr_pop = _pick_arr(daily_raw, "precipitation_probability_max", gm)
            arr_wc = _pick_arr(daily_raw, "weather_code", gm)
            arr_ws = _pick_arr(daily_raw, "wind_speed_10m_max", gm)
            arr_wd = _pick_arr(daily_raw, "wind_direction_10m_dominant", gm)

            tmax = float(arr_max[i]) if i < len(arr_max) and arr_max[i] is not None else None
            tmin = float(arr_min[i]) if i < len(arr_min) and arr_min[i] is not None else None
            pmm = float(arr_pmm[i]) if i < len(arr_pmm) and arr_pmm[i] is not None else None
            pop = float(arr_pop[i]) if i < len(arr_pop) and arr_pop[i] is not None else None
            wc = int(arr_wc[i]) if i < len(arr_wc) and arr_wc[i] is not None else None
            ws = float(arr_ws[i]) if i < len(arr_ws) and arr_ws[i] is not None else None
            wd = float(arr_wd[i]) if i < len(arr_wd) and arr_wd[i] is not None else None

            if tmax is not None:
                tmax_vals[gm] = tmax
            if tmin is not None:
                tmin_vals[gm] = tmin
            if pmm is not None:
                pmm_vals[gm] = pmm
            if pop is not None:
                pop_vals[gm] = pop
            if wc is not None:
                wcode_vals[gm] = wc
            if ws is not None:
                ws_vals[gm] = ws
            if wd is not None:
                wd_vals[gm] = wd

            smap[gm] = {"tmax": tmax, "tmin": tmin, "precip_mm": pmm, "precip_prob": pop}

        # 国内3社のリアルタイム予報をマージ（今日・明日）
        if d_str in domestic_by_date:
            for src_id, dvals in domestic_by_date[d_str].items():
                smap[src_id] = dvals

        raw_tmax = _weighted_avg(tmax_vals, w_tmax)
        raw_tmin = _weighted_avg(tmin_vals, w_tmin)
        raw_pmm = _weighted_avg(pmm_vals, w_rain) or 0.0
        raw_pop = _weighted_avg(pop_vals, w_rain)

        try:
            lead_i = (datetime.date.fromisoformat(d_str) - today_date).days
        except ValueError:
            lead_i = 1
        use_models = m0_by_t if lead_i <= 0 else m1_by_t

        # 採点用と完全同一の予測コアを呼び出す（再合成や独自計算のズレを排除）
        pred_res = predict_day_from_smap(use_models, smap, d_str, lead_days=max(0, lead_i), dist_km=dist_km)
        final_tmax = pred_res["tmax"] if pred_res["tmax"] is not None else raw_tmax
        final_tmin = pred_res["tmin"] if pred_res["tmin"] is not None else raw_tmin
        if final_tmax is not None and final_tmin is not None and final_tmin > final_tmax:
            final_tmin = final_tmax

        # 降水確率: 学習済みAIの較正結果をそのまま使用（モデル未学習時のみ raw_pop へフォールバック）
        if pred_res["rain_prob"] is not None:
            final_pop_exact = int(round(pred_res["rain_prob"]))
            final_pop = int(round(max(0.0, min(100.0, pred_res["rain_prob"])) / 10.0) * 10)
        elif raw_pop is not None:
            final_pop_exact = int(round(raw_pop))
            final_pop = int(round(max(0.0, min(100.0, raw_pop)) / 10.0) * 10)
        else:
            est = min(90.0, raw_pmm * 25.0)
            final_pop_exact = int(round(est))
            final_pop = int(round(est / 10.0) * 10)

        if raw_tmax is not None and final_tmax is not None and raw_tmin is not None and final_tmin is not None:
            daily_bias_by_date[d_str] = 0.5 * ((final_tmax - raw_tmax) + (final_tmin - raw_tmin))
        else:
            daily_bias_by_date[d_str] = 0.0

        wx_ja = _weighted_weather_ja(wcode_vals, w_rain, rain_mm=raw_pmm, pop=final_pop)

        if d_str >= today_str:
            weekly_out.append({
                "date": d_str,
                "weather": wx_ja,
                "high": int(round(final_tmax)) if final_tmax is not None else None,
                "low": int(round(final_tmin)) if final_tmin is not None else None,
                "pop": final_pop,
            })

        if d_str in (today_str, tomorrow_str):
            if d_str == today_str:
                today_spread = pred_res["spread_tmax"]
                today_confidence = pred_res["confidence"]
                today_tmax_err = pred_res["tmax_err"]
                today_tmin_err = pred_res["tmin_err"]
            wd_avg = _weighted_circular_deg(wd_vals, w_temp)
            ws_avg = _weighted_avg(ws_vals, w_temp)
            wind_str = f"{_deg_to_dir16(wd_avg) or ''} {ws_avg:.1f}m/s".strip() if ws_avg is not None else None
            overview_days.append({
                "label": "今日" if d_str == today_str else "明日",
                "date": d_str,
                "weather": wx_ja,
                "high": int(round(final_tmax)) if final_tmax is not None else None,
                "low": int(round(final_tmin)) if final_tmin is not None else None,
                "highExact": round(final_tmax, 1) if final_tmax is not None else None,
                "lowExact": round(final_tmin, 1) if final_tmin is not None else None,
                "highErr": pred_res["tmax_err"],
                "lowErr": pred_res["tmin_err"],
                "rainProb": final_pop,
                "rainProbExact": final_pop_exact,
                "precip": [None, None, None, None],
                "precipLabels": ["00-06", "06-12", "12-18", "18-24"],
                "wind": wind_str,
            })

    # 2) Hourly（現在時刻から48時間分 + 6時間ブロック降水確率集計 + 現在値）
    h_times = hourly_raw.get("time") or []
    now_hour_str = now_jst.strftime("%Y-%m-%dT%H:00")
    hourly_out = []
    current_out = None
    block_pops: dict[str, list[list[float]]] = {
        today_str: [[], [], [], []],
        tomorrow_str: [[], [], [], []],
    }

    for i, ts in enumerate(h_times):
        d_str = ts[:10]
        hh = int(ts[11:13]) if len(ts) >= 13 else 0
        t_vals, pmm_vals, pop_vals, wc_vals, ws_vals, wd_vals, hum_vals, pres_vals = {}, {}, {}, {}, {}, {}, {}, {}

        for gm in GLOBAL_MODELS:
            for key_name, dest, cast in (
                ("temperature_2m", t_vals, float),
                ("precipitation", pmm_vals, float),
                ("precipitation_probability", pop_vals, float),
                ("weather_code", wc_vals, int),
                ("wind_speed_10m", ws_vals, float),
                ("wind_direction_10m", wd_vals, float),
                ("relative_humidity_2m", hum_vals, float),
                ("pressure_msl", pres_vals, float),
            ):
                arr = _pick_arr(hourly_raw, key_name, gm)
                if i < len(arr) and arr[i] is not None:
                    dest[gm] = cast(arr[i])

        raw_t = _weighted_avg(t_vals, w_temp)
        bias = daily_bias_by_date.get(d_str, 0.0)
        cal_t = round(raw_t + bias, 1) if raw_t is not None else None
        cal_mm = round(max(0.0, _weighted_avg(pmm_vals, w_rain) or 0.0), 1)
        raw_pop = _weighted_avg(pop_vals, w_rain)
        if raw_pop is None:
            raw_pop = min(90.0, cal_mm * 35.0) if cal_mm >= 0.1 else 0.0
        cal_pop = int(round(max(0.0, min(100.0, raw_pop)) / 10.0) * 10)
        cal_ws = round(_weighted_avg(ws_vals, w_temp), 1) if ws_vals else None
        cal_wd = _deg_to_dir16(_weighted_circular_deg(wd_vals, w_temp))
        cal_hum = int(round(_weighted_avg(hum_vals, w_temp))) if hum_vals else None
        cal_pres = round(_weighted_avg(pres_vals, w_temp), 1) if pres_vals else None
        wx_ja = _weighted_weather_ja(wc_vals, w_rain, rain_mm=cal_mm, pop=cal_pop)

        if d_str in block_pops:
            b_idx = min(3, hh // 6)
            block_pops[d_str][b_idx].append(float(cal_pop))

        if ts == now_hour_str or (current_out is None and ts >= now_hour_str):
            current_out = {
                "temp": cal_t,
                "humidity": float(cal_hum) if cal_hum is not None else None,
                "pressure": cal_pres,
                "wind": cal_ws,
                "weather": wx_ja,
            }

        if ts >= now_hour_str and len(hourly_out) < 48:
            hourly_out.append({
                "time": ts,
                "weather": wx_ja,
                "temp": cal_t,
                "rainMm": cal_mm,
                "pop": cal_pop,
                "wind": cal_ws,
                "windDir": cal_wd,
                "humidity": cal_hum,
            })

    cur_block = min(3, now_jst.hour // 6)
    for od in overview_days:
        d_str = od["date"]
        blocks = block_pops.get(d_str) or [[], [], [], []]
        out_p = []
        for bi in range(4):
            if d_str == today_str and bi < cur_block:
                out_p.append(None)
            elif blocks[bi]:
                out_p.append(_combine_6h_pop(blocks[bi]))
            else:
                out_p.append(od["rainProb"])
        od["precip"] = out_p

    active_summary = []
    for (ld, tgt), m in sorted(models.items()):
        active_summary.append({
            "target": tgt,
            "leadDays": ld,
            "stage": m["stage"],
            "valMae": m["valMae"],
            "valBrier": m["valBrier"],
            "trainSamples": m["trainSamples"],
            "valSamples": m["valSamples"],
            "trainedAt": m["trainedAt"],
            "weights": m["weights"],
        })

    # 実運用成績が7日以上貯まったら live を主表示、それまでは backtest を参考表示として明確に区別
    ranking_mode = "live" if live_ai_days >= 7 else "backtest"
    primary_ranking = live_ranking if ranking_mode == "live" else backtest_ranking

    return {
        "enabled": True,
        "legalNotice": "個人・家族内の非公開利用限定（気象業務法配慮）",
        "generatedAt": now_jst.isoformat(timespec="seconds"),
        "location": f"ソラクラベAI（{nearest['name']}学習モデル）",
        "nearestCity": {
            "id": nearest["id"],
            "name": nearest["name"],
            "stationId": nearest["station_id"],
            "distanceKm": dist_km,
        },
        "stage": stage,
        "confidence": today_confidence,
        "spreadTmax": today_spread,
        "predTmaxErr": today_tmax_err,
        "predTminErr": today_tmin_err,
        "trainSamples": train_samples,
        "domesticIntegrated": bool(domestic_by_date),
        "weights": {
            "tmax": w_tmax,
            "tmin": w_tmin,
            "rain": w_rain,
        },
        "overview": {
            "location": f"SoraKurabe AI ({nearest['name']}モデル {stage})",
            "current": current_out,
            "days": overview_days,
        },
        "hourly": {
            "location": f"SoraKurabe AI ({nearest['name']}モデル {stage})",
            "stepHours": 1,
            "points": hourly_out,
        },
        "weekly": weekly_out,
        "activeModels": active_summary,
        "scoreboard": {
            "cityName": nearest["name"],
            "days": 30,
            "leadDays": 1,
            "rankingMode": ranking_mode,
            "liveSampleDays": live_ai_days,
            "trainSamples": train_samples,
            "totalObsDays": obs_count,
            "domesticLoggedDays": dom_days,
            "ranking": primary_ranking,
            "liveRanking": live_ranking,
            "backtestRanking": backtest_ranking,
        },
    }
