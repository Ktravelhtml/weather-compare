import datetime
import json
import math
import pickle
import threading
import time
import urllib.request
from zoneinfo import ZoneInfo

import numpy as np

from config import CITIES, CITY_BY_ID, DB_PATH, GLOBAL_MODELS, SOURCE_LABELS
from db import get_conn
from trainer import _build_features_for_record

JST = ZoneInfo("Asia/Tokyo")
UA = "SoraKurabeAI/1.0 (+https://github.com/Ktravelhtml/weather-compare)"

DIRS16 = [
    "北", "北北東", "北東", "東北東", "東", "東南東", "南東", "南南東",
    "南", "南南西", "南西", "西南西", "西", "西北西", "北西", "北北西",
]

_CACHE_TTL = 600.0  # 10分キャッシュ（緯度経度0.02°グリッド）
_cache_lock = threading.Lock()
_om_cache: dict[tuple[float, float], tuple[float, dict]] = {}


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
        # キャッシュ肥大化防止（最大500地点）
        if len(_om_cache) > 500:
            oldest_k = min(_om_cache, key=lambda k: _om_cache[k][0])
            _om_cache.pop(oldest_k, None)
        _om_cache[key] = (now, data)
    return data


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
    # 重み付き投票（日本語天気バケット）
    bucket_w: dict[str, float] = {}
    for k, c in codes.items():
        ja = _wmo_to_ja(c)
        w = max(0.05, float(weights.get(k, 0.25)))
        bucket_w[ja] = bucket_w.get(ja, 0.0) + w
    best = max(bucket_w.items(), key=lambda kv: kv[1])[0]
    # 降水量がはっきりあるのに晴れ判定になる不整合を防止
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


def _predict_with_model(m: dict | None, smap: dict, date_str: str, target: str) -> tuple[float | None, float | None]:
    if not m or not m.get("artifact"):
        return None, None
    art = m["artifact"]
    x, _ = _build_features_for_record(smap, date_str, target, m["features"])
    if x is None:
        return None, None
    xs = art["scaler"].transform(x.reshape(1, -1))
    if art["kind"] == "reg":
        pred = float(art["linear"].predict(xs)[0])
        if art.get("lgb") is not None:
            pred = 0.6 * pred + 0.4 * float(art["lgb"].predict(x.reshape(1, -1))[0])
        err = round(max(0.5, float(art.get("residual_std", 1.2))), 1)
        return pred, err
    else:
        prob = float(art["linear"].predict_proba(xs)[0, 1])
        if art.get("lgb") is not None:
            prob = 0.6 * prob + 0.4 * float(art["lgb"].predict_proba(x.reshape(1, -1))[0, 1])
        return max(0.0, min(100.0, prob * 100.0)), None


def _pick_arr(container: dict, prefix: str, model: str):
    arr = container.get(f"{prefix}_{model}")
    if arr is None and len(GLOBAL_MODELS) == 1:
        arr = container.get(prefix)
    return arr or []


def build_ai_full(lat: float | None, lon: float | None, city_id: str | None = None, db_path: str = DB_PATH) -> dict:
    """任意の日本の緯度経度に対して、最寄り学習都市のActiveモデルと重みを使い
    4社目（SoraKurabe Blend AI）の overview / hourly(48h) / weekly(10d) / scoreboard を一括生成する。
    """
    nearest, dist_km = find_nearest_city(lat, lon, city_id)
    use_lat = float(lat) if lat is not None else float(nearest["lat"])
    use_lon = float(lon) if lon is not None else float(nearest["lon"])

    om = _fetch_open_meteo_ensemble(use_lat, use_lon)
    hourly_raw = om.get("hourly") or {}
    daily_raw = om.get("daily") or {}

    with get_conn(db_path) as conn:
        models = _load_active_models(conn, nearest["id"])
        # 30日成績表（lead=1）
        since = (datetime.datetime.now(JST).date() - datetime.timedelta(days=30)).isoformat()
        sb_rows = conn.execute(
            """
            SELECT source_id, COUNT(*) as n_days,
                   AVG(abs_err_tmax) as mae_tmax, AVG(abs_err_tmin) as mae_tmin,
                   AVG(rain_hit) as rain_hit_rate, AVG(brier_score) as avg_brier
            FROM daily_scores
            WHERE city_id = ? AND lead_days = 1 AND target_date >= ?
            GROUP BY source_id
            """,
            (nearest["id"], since),
        ).fetchall()
        ranking = []
        for r in sb_rows:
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
        ranking.sort(key=lambda x: (x["maeTmax"] is None, x["maeTmax"] or 99.0))
        obs_count = conn.execute(
            "SELECT COUNT(*) FROM amedas_observations WHERE city_id = ?", (nearest["id"],)
        ).fetchone()[0]
        dom_days = conn.execute(
            "SELECT COUNT(DISTINCT target_date) FROM forecast_snapshots WHERE city_id = ? AND is_bootstrap = 0 AND source_id IN ('weathernews','yahoo','tenki')",
            (nearest["id"],),
        ).fetchone()[0]

    # 代表重み（lead=0 / lead=1 の Active モデルから）
    m0_tmax = models.get((0, "tmax")) or models.get((1, "tmax"))
    m0_tmin = models.get((0, "tmin")) or models.get((1, "tmin"))
    m0_rain = models.get((0, "rain")) or models.get((1, "rain"))
    m1_tmax = models.get((1, "tmax")) or m0_tmax
    m1_tmin = models.get((1, "tmin")) or m0_tmin
    m1_rain = models.get((1, "rain")) or m0_rain

    w_tmax = (m0_tmax or {}).get("weights") or {m: 0.25 for m in GLOBAL_MODELS}
    w_tmin = (m0_tmin or {}).get("weights") or {m: 0.25 for m in GLOBAL_MODELS}
    w_rain = (m0_rain or {}).get("weights") or {m: 0.25 for m in GLOBAL_MODELS}
    # 1時間ごとの気温重み（最高・最低重みの平均）
    w_temp = {m: 0.5 * (w_tmax.get(m, 0.25) + w_tmin.get(m, 0.25)) for m in GLOBAL_MODELS}
    stage = (m0_tmax or {}).get("stage", "v1")

    now_jst = datetime.datetime.now(JST)
    today_str = now_jst.date().isoformat()
    tomorrow_str = (now_jst.date() + datetime.timedelta(days=1)).isoformat()

    # 1) Daily（今日・明日 + 週間最大10日）をまず構築してバイアス補正量を算出
    d_dates = daily_raw.get("time") or []
    weekly_out = []
    daily_bias_by_date: dict[str, float] = {}
    overview_days = []
    today_spread = None
    today_tmax_err = 1.0
    today_tmin_err = 1.2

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

        raw_tmax = _weighted_avg(tmax_vals, w_tmax)
        raw_tmin = _weighted_avg(tmin_vals, w_tmin)
        raw_pmm = _weighted_avg(pmm_vals, w_rain) or 0.0
        raw_pop = _weighted_avg(pop_vals, w_rain)

        # Active Ridge/Logistic モデルでバイアス補正（今日=lead0, 明日以降=lead1モデル）
        mt_max = m0_tmax if d_str == today_str else m1_tmax
        mt_min = m0_tmin if d_str == today_str else m1_tmin
        mt_rain = m0_rain if d_str == today_str else m1_rain

        pred_tmax, err_max = _predict_with_model(mt_max, smap, d_str, "tmax")
        pred_tmin, err_min = _predict_with_model(mt_min, smap, d_str, "tmin")
        pred_rain, _ = _predict_with_model(mt_rain, smap, d_str, "rain")

        # 学習地点から大きく離れている場合（100km超）はバイアス補正を控えめに安全ブレンド
        cal_alpha = 1.0 if dist_km <= 80.0 else max(0.35, 1.0 - (dist_km - 80.0) / 400.0)
        final_tmax = (cal_alpha * pred_tmax + (1.0 - cal_alpha) * raw_tmax) if (pred_tmax is not None and raw_tmax is not None) else (pred_tmax if pred_tmax is not None else raw_tmax)
        final_tmin = (cal_alpha * pred_tmin + (1.0 - cal_alpha) * raw_tmin) if (pred_tmin is not None and raw_tmin is not None) else (pred_tmin if pred_tmin is not None else raw_tmin)
        if final_tmax is not None and final_tmin is not None and final_tmin > final_tmax:
            final_tmin = final_tmax

        # 降水確率: Logistic 較正値と Open-Meteo 確率をブレンドし 10% 刻みに丸める（国内サイトと統一感）
        if pred_rain is not None and raw_pop is not None:
            final_pop_f = 0.65 * pred_rain + 0.35 * raw_pop
        elif pred_rain is not None:
            final_pop_f = pred_rain
        elif raw_pop is not None:
            final_pop_f = raw_pop
        else:
            final_pop_f = min(90.0, raw_pmm * 25.0)
        final_pop = int(round(max(0.0, min(100.0, final_pop_f)) / 10.0) * 10)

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
                if len(tmax_vals) >= 2:
                    today_spread = round(float(np.std(list(tmax_vals.values()))), 2)
                if err_max is not None:
                    today_tmax_err = err_max
                if err_min is not None:
                    today_tmin_err = err_min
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
                "highErr": err_max or 1.0,
                "lowErr": err_min or 1.2,
                "rainProb": final_pop,
                "precip": [None, None, None, None],  # 下の hourly 集計で埋める
                "precipLabels": ["00-06", "06-12", "12-18", "18-24"],
                "wind": wind_str,
            })

    # 2) Hourly（現在時刻から48時間分 + 6時間ブロック降水確率集計 + 現在値）
    h_times = hourly_raw.get("time") or []
    now_hour_str = now_jst.strftime("%Y-%m-%dT%H:00")
    hourly_out = []
    current_out = None
    # date -> block_idx(0..3) -> list of pops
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

    # overview_days の 6時間ごと降水確率を埋める（今日の過去時間帯は None）
    cur_block = min(3, now_jst.hour // 6)
    for od in overview_days:
        d_str = od["date"]
        blocks = block_pops.get(d_str) or [[], [], [], []]
        out_p = []
        for bi in range(4):
            if d_str == today_str and bi < cur_block:
                out_p.append(None)
            elif blocks[bi]:
                out_p.append(int(round(max(blocks[bi]) / 10.0) * 10))
            else:
                out_p.append(od["rainProb"])
        od["precip"] = out_p

    if today_spread is not None and today_spread <= 0.8:
        confidence = "high"
    elif today_spread is not None and today_spread <= 1.8:
        confidence = "medium"
    else:
        confidence = "medium"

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
        "confidence": confidence,
        "spreadTmax": today_spread,
        "predTmaxErr": today_tmax_err,
        "predTminErr": today_tmin_err,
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
            "totalObsDays": obs_count,
            "domesticLoggedDays": dom_days,
            "ranking": ranking,
        },
    }
