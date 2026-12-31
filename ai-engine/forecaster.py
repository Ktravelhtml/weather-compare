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


def _wmo_to_ja_hourly(code: int | None) -> str | None:
    """1時間天気用の単体天気（晴れ/くもり/雨/雪など。1時間枠で『晴時々曇』のような複合表現は出さない）"""
    if code is None:
        return None
    c = int(code)
    if c in (0, 1):
        return "晴れ"
    if c in (2, 3):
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


def _bucket_basic(ja: str | None) -> str | None:
    if not ja:
        return None
    if "雷" in ja:
        return "雨"
    if "雪" in ja:
        return "雪"
    if "雨" in ja:
        return "雨"
    if "晴" in ja:
        return "晴れ"
    return "くもり"


def _summarize_day_weather_from_hourly(day_hours: list[tuple[int, str, float]]) -> str | None:
    """1日の時間別推移 [(hour, single_weather_ja, rain_mm), ...] から
    『雨のち晴れ』『曇一時雨』『晴時々曇』など日本の天気予報らしい複合天気を生成する。
    ※ 重要度S1: 日中(06..21時)の天気を重視しつつ、深夜・早朝(00..05時)および深夜(22..23時)の
       雨・雪・雷を絶対に消さない（例: 0〜5時大雨60mm＋日中晴れ → 『雨のち晴れ』）。
    """
    if not day_hours:
        return None

    early = [(h, w, mm) for (h, w, mm) in day_hours if h < 6]
    daytime = [(h, w, mm) for (h, w, mm) in day_hours if 6 <= h <= 21]
    late = [(h, w, mm) for (h, w, mm) in day_hours if h >= 22]
    use = daytime if len(daytime) >= 4 else day_hours

    def _precip_kind(seg: list[tuple[int, str, float]], min_hrs: int = 1, min_mm: float = 1.0) -> str | None:
        if not seg:
            return None
        thunder_hrs = sum(1 for _, w, _ in seg if w and "雷" in w)
        snow_hrs = sum(1 for _, w, _ in seg if _bucket_basic(w) == "雪")
        rain_hrs = sum(1 for _, w, mm in seg if (_bucket_basic(w) == "雨" or mm >= 0.5))
        tot_mm = sum(mm for _, _, mm in seg)
        if thunder_hrs >= 1:
            return "雷雨"
        if snow_hrs >= min_hrs:
            return "雪"
        if rain_hrs >= min_hrs or tot_mm >= min_mm:
            return "雨"
        return None

    am = [(h, w, mm) for (h, w, mm) in use if h < 12]
    pm = [(h, w, mm) for (h, w, mm) in use if h >= 12]

    def dominant(seg: list[tuple[int, str, float]]) -> str | None:
        if not seg:
            return None
        counts: dict[str, float] = {}
        rain_hrs = 0
        snow_hrs = 0
        for _, w, mm in seg:
            b = _bucket_basic(w) or "くもり"
            if b == "雪":
                snow_hrs += 1
            elif b == "雨" or mm >= 0.5:
                rain_hrs += 1
                b = "雨"
            counts[b] = counts.get(b, 0.0) + 1.0
        n = len(seg)
        if snow_hrs >= max(2, n * 0.35):
            return "雪"
        if rain_hrs >= max(2, n * 0.40):
            return "雨"
        return max(counts.items(), key=lambda kv: kv[1])[0]

    am_dom = dominant(am)
    pm_dom = dominant(pm)
    all_dom = dominant(use)

    total_rain_hrs = sum(1 for _, w, mm in use if (_bucket_basic(w) == "雨" or mm >= 0.5))
    total_snow_hrs = sum(1 for _, w, mm in use if _bucket_basic(w) == "雪")
    total_sun_hrs = sum(1 for _, w, _ in use if _bucket_basic(w) == "晴れ")
    total_cloud_hrs = sum(1 for _, w, _ in use if _bucket_basic(w) == "くもり")
    n_use = len(use)

    early_precip = _precip_kind(early, min_hrs=2, min_mm=1.0)
    late_precip = _precip_kind(late, min_hrs=1, min_mm=1.0)

    # 前半と後半で明確に天気が変わる場合 → 「〇〇のち△△」
    if am_dom and pm_dom and am_dom != pm_dom:
        return f"{am_dom}のち{pm_dom}"

    base = am_dom or pm_dom or all_dom
    if not base:
        return None

    # 深夜・早朝(00..05時)の有意な降水があり、日中は晴れ/くもりの場合 → 「雨のち晴れ」等
    if base in ("晴れ", "くもり") and early_precip and total_rain_hrs == 0 and total_snow_hrs == 0:
        return f"{early_precip}のち{base}"

    # 日中は晴れ/くもりで、夜遅く(22..23時)に降水が始まる場合 → 「晴れのち雨」等
    if base in ("晴れ", "くもり") and late_precip and total_rain_hrs == 0 and total_snow_hrs == 0:
        return f"{base}のち{late_precip}"

    # 一時的な雨/雪（1〜3時間程度）
    if base in ("晴れ", "くもり"):
        if total_snow_hrs >= 1:
            return f"{base}一時雪"
        if total_rain_hrs >= 1:
            return f"{base}一時雨"
        if base == "晴れ" and total_cloud_hrs >= max(2, n_use * 0.25):
            return "晴時々曇"
        if base == "くもり" and total_sun_hrs >= max(2, n_use * 0.25):
            return "曇時々晴"
    elif base == "雨":
        if total_rain_hrs <= max(3, int(n_use * 0.35)):
            return "曇時々雨"
        if total_sun_hrs >= 3:
            return "雨時々晴"
    return base


def _deg_to_dir16(deg: float | None) -> str | None:
    if deg is None:
        return None
    idx = int(((float(deg) % 360.0) + 11.25) // 22.5) % 16
    return DIRS16[idx]


def _fetch_open_meteo_ensemble(lat: float, lon: float) -> dict:
    # 重要度S1: JSTの日付をキャッシュキーに含め、午前0時の日付変更で自動無効化する
    today_jst = datetime.datetime.now(JST).date().isoformat()
    key = (round(lat, 2), round(lon, 2), today_jst)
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
    """国内3社（weathernews / yahoo / tenki）の当日・翌日予報を weather-compare から取得。
    ※ 重要度S1: キャッシュキーに JST日付(today)を含め、0:00 JST 日付変更時に自動無効化する。
    """
    now = time.time()
    cache_key = (city_id, today.isoformat())
    with _cache_lock:
        hit = _dom_cache.get(cache_key)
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
                _dom_cache[cache_key] = (now, payload)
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


def _weighted_weather_hourly_ja(codes: dict[str, int], weights: dict[str, float], rain_mm: float | None = None) -> str | None:
    """1時間天気用の単体天気を決定。全モデル欠損なら None を返す（くもりを捏造しない）。"""
    if not codes and rain_mm is None:
        return None
    if not codes:
        if rain_mm is not None and rain_mm >= 3.0:
            return "大雨"
        if rain_mm is not None and rain_mm >= 0.5:
            return "雨"
        return None

    bucket_w: dict[str, float] = {}
    for k, c in codes.items():
        ja = _wmo_to_ja_hourly(c)
        if not ja:
            continue
        w = max(0.05, float(weights.get(k, 0.25)))
        bucket_w[ja] = bucket_w.get(ja, 0.0) + w
    if not bucket_w:
        return None
    best = max(bucket_w.items(), key=lambda kv: kv[1])[0]
    if rain_mm is not None:
        if rain_mm >= 3.0 and "雨" not in best and "雪" not in best:
            return "大雨"
        if rain_mm >= 0.5 and "雨" not in best and "雪" not in best:
            return "雨"
    return best


def _weighted_weather_daily_ja(codes: dict[str, int], weights: dict[str, float], daily_rain_mm: float | None = None) -> str | None:
    """重要度S2: 日別フォールバック専用の天気判定（1日合計降水量を1時間降水量のしきい値と混同しない）。
    - 日合計 >= 30.0mm の場合のみ大雨へ昇格
    - 日合計 >= 2.0mm の場合は通常の雨（3.1mm程度で「大雨」にしない）
    """
    if not codes:
        if daily_rain_mm is not None:
            if daily_rain_mm >= 30.0:
                return "大雨"
            if daily_rain_mm >= 2.0:
                return "雨"
        return None

    bucket_w: dict[str, float] = {}
    for k, c in codes.items():
        ja = _wmo_to_ja_hourly(c)
        if not ja:
            continue
        w = max(0.05, float(weights.get(k, 0.25)))
        bucket_w[ja] = bucket_w.get(ja, 0.0) + w
    if not bucket_w:
        return None
    best = max(bucket_w.items(), key=lambda kv: kv[1])[0]
    if daily_rain_mm is not None:
        if daily_rain_mm >= 30.0 and "雪" not in best:
            return "大雨"
        if daily_rain_mm >= 2.0 and "雨" not in best and "雪" not in best:
            return "雨"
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


def _query_ranking(conn, table: str, city_id: str, lead_days: int | None, since: str) -> list[dict]:
    valid_clause = "(abs_err_tmax IS NOT NULL OR abs_err_tmin IS NOT NULL OR rain_hit IS NOT NULL)"
    if lead_days is None:
        rows = conn.execute(
            f"""
            SELECT source_id,
                   COUNT(*) as n_days,
                   COUNT(abs_err_tmax) as n_tmax,
                   COUNT(abs_err_tmin) as n_tmin,
                   COUNT(rain_hit) as n_rain,
                   AVG(abs_err_tmax) as mae_tmax, AVG(abs_err_tmin) as mae_tmin,
                   AVG(rain_hit) as rain_hit_rate, AVG(brier_score) as avg_brier
            FROM {table}
            WHERE city_id = ? AND target_date >= ? AND {valid_clause}
            GROUP BY source_id
            """,
            (city_id, since),
        ).fetchall()
    else:
        rows = conn.execute(
            f"""
            SELECT source_id,
                   COUNT(*) as n_days,
                   COUNT(abs_err_tmax) as n_tmax,
                   COUNT(abs_err_tmin) as n_tmin,
                   COUNT(rain_hit) as n_rain,
                   AVG(abs_err_tmax) as mae_tmax, AVG(abs_err_tmin) as mae_tmin,
                   AVG(rain_hit) as rain_hit_rate, AVG(brier_score) as avg_brier
            FROM {table}
            WHERE city_id = ? AND lead_days = ? AND target_date >= ? AND {valid_clause}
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
            "tmaxDays": r["n_tmax"],
            "tminDays": r["n_tmin"],
            "rainDays": r["n_rain"],
            "maeTmax": round(r["mae_tmax"], 2) if r["mae_tmax"] is not None else None,
            "maeTmin": round(r["mae_tmin"], 2) if r["mae_tmin"] is not None else None,
            "rainHitRate": round(r["rain_hit_rate"] * 100.0, 1) if r["rain_hit_rate"] is not None else None,
            "brierScore": round(r["avg_brier"], 4) if r["avg_brier"] is not None else None,
        })
    ranking.sort(key=lambda x: (x["maeTmax"] is None, 99.0 if x["maeTmax"] is None else x["maeTmax"]))
    return ranking


def _pick_arr(container: dict, prefix: str, model: str):
    arr = container.get(f"{prefix}_{model}")
    if arr is None and len(GLOBAL_MODELS) == 1:
        arr = container.get(prefix)
    return arr or []


def _calibrate_6h_blocks_to_daily(
    raw_blocks: list[list[float]],
    daily_pop: int | None,
    is_today: bool,
    cur_block: int,
) -> list[int | None]:
    """日別AI降水確率と6時間ブロック確率を全時間軸で整合させる（重要度S2/S3/A2）。
    - 時間別データが全時間帯欠損なら [None, None, None, None] を返す（一律確率の捏造を廃止）
    - 当日終了済み時間帯の雨を未来の0%時間帯へ再配分しない（全4ブロックの最大値でスケール算出）
    - max(6h_blocks) <= daily_pop を保証する
    """
    all_block_maxes: list[float | None] = [
        max(raw_blocks[bi]) if raw_blocks[bi] else None for bi in range(4)
    ]
    valid_all = [v for v in all_block_maxes if v is not None]
    if not valid_all:
        # A2: 時間別データが完全に欠損している場合は一律確率を捏造せず None のまま返す
        return [None, None, None, None]

    full_day_max = max(valid_all)
    out: list[int | None] = []
    for bi in range(4):
        if is_today and bi < cur_block:
            out.append(None)
            continue
        v = all_block_maxes[bi]
        if v is None:
            out.append(None)
            continue
        if daily_pop is None:
            out.append(int(round(max(0.0, min(100.0, v)) / 10.0) * 10))
            continue
        if full_day_max > 0.0:
            # S3: 終了済み時間帯を含む1日全体の最大値で比率スケーリング → 未来の0%時間帯は0%のまま維持！
            scaled = v * (float(daily_pop) / full_day_max)
            rounded = int(round(max(0.0, min(float(daily_pop), scaled)) / 10.0) * 10)
            out.append(rounded)
        elif daily_pop >= 30:
            # A1: 全時間帯の元予報が0%なのに日別AI確率が高い(>=30%)場合、降る時間帯が特定できないため
            # 矛盾する「全時間帯0%」は出さず時間帯不明(None)として返す
            out.append(None)
        else:
            # 低確率(0〜20%)かつ全時間帯0%なら素直に0%
            out.append(0)
    return out


def _calibrate_hourly_pop_to_daily(raw_pop: float | None, raw_day_max: float | None, daily_pop: int | None) -> int | None:
    """重要度S2/A1: 1時間降水確率も6時間ブロックと同一の日別スケールで較正し、1h/6h/日別の矛盾を完全解消する。
    全24時間の元予報が0%なのに日別AI確率が高い(>=30%)場合は、6時間予報と同じく時間帯不明(None)を返す。
    """
    if raw_pop is None:
        return None
    if daily_pop is None:
        return int(round(max(0.0, min(100.0, raw_pop)) / 10.0) * 10)
    if raw_day_max is not None and raw_day_max > 0.0:
        scaled = raw_pop * (float(daily_pop) / raw_day_max)
        return int(round(max(0.0, min(float(daily_pop), scaled)) / 10.0) * 10)
    if daily_pop >= 30:
        return None
    return 0


def build_ai_full(lat: float | None, lon: float | None, city_id: str | None = None, db_path: str = DB_PATH) -> dict:
    """任意の日本の緯度経度に対して、最寄り学習都市のActiveモデルと重みを使い
    4社目（SoraKurabe Blend AI）の overview / hourly(48h) / weekly(10d) / scoreboard を一括生成する。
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

    domestic_by_date = _fetch_domestic_smap(nearest["id"], today_date) if dist_km <= 50.0 else {}

    with get_conn(db_path) as conn:
        models = _load_active_models(conn, nearest["id"])
        since = (today_date - datetime.timedelta(days=30)).isoformat()
        # 重要度A1: 実運用ランキングと liveSampleDays は必ず同一 lead_days から集計する
        live_ranking_lead1 = _query_ranking(conn, "daily_scores", nearest["id"], 1, since)
        live_ranking_lead0 = _query_ranking(conn, "daily_scores", nearest["id"], 0, since)
        if live_ranking_lead1:
            selected_live_lead = 1
            live_ranking = live_ranking_lead1
        elif live_ranking_lead0:
            selected_live_lead = 0
            live_ranking = live_ranking_lead0
        else:
            selected_live_lead = 1
            live_ranking = []
        backtest_ranking = _query_ranking(conn, "backtest_scores", nearest["id"], 1, since)
        obs_count = conn.execute(
            "SELECT COUNT(*) FROM amedas_observations WHERE city_id = ?", (nearest["id"],)
        ).fetchone()[0]
        dom_days = conn.execute(
            "SELECT COUNT(DISTINCT target_date) FROM forecast_snapshots WHERE city_id = ? AND is_bootstrap = 0 AND source_id IN ('weathernews','yahoo','tenki')",
            (nearest["id"],),
        ).fetchone()[0]
        live_ai_days = conn.execute(
            """
            SELECT COUNT(DISTINCT target_date) FROM daily_scores
            WHERE city_id = ? AND lead_days = ? AND source_id = 'ai_blend' AND target_date >= ?
              AND (abs_err_tmax IS NOT NULL OR abs_err_tmin IS NOT NULL OR rain_hit IS NOT NULL)
            """,
            (nearest["id"], selected_live_lead, since),
        ).fetchone()[0]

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

    # 1) Daily（今日・明日 + 週間最大10日）の数値予測・バイアス算出
    d_dates = daily_raw.get("time") or []
    daily_bias_by_date: dict[str, float] = {}
    daily_info: dict[str, dict] = {}
    today_spread = None
    today_confidence = "low"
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

            if any(v is not None for v in (tmax, tmin, pmm, pop)):
                smap[gm] = {"tmax": tmax, "tmin": tmin, "precip_mm": pmm, "precip_prob": pop}

        if d_str in domestic_by_date:
            for src_id, dvals in domestic_by_date[d_str].items():
                if any(dvals.get(k) is not None for k in ("tmax", "tmin", "precip_prob")):
                    smap[src_id] = dvals

        has_any_data = bool(tmax_vals or tmin_vals or pmm_vals or pop_vals or wcode_vals or smap)
        if not has_any_data:
            # S3: 全モデル欠損時は「くもり・0%」を絶対に捏造せず欠損(None)を返す
            daily_bias_by_date[d_str] = 0.0
            daily_info[d_str] = {
                "dataAvailable": False,
                "weather": None,
                "high": None,
                "low": None,
                "highExact": None,
                "lowExact": None,
                "highErr": None,
                "lowErr": None,
                "rainProb": None,
                "rainProbExact": None,
                "wind": None,
                "confidence": "low",
                "spread_tmax": None,
            }
            if d_str == today_str:
                today_confidence = "low"
                today_spread = None
                today_tmax_err = None
                today_tmin_err = None
            continue

        raw_tmax = _weighted_avg(tmax_vals, w_tmax)
        raw_tmin = _weighted_avg(tmin_vals, w_tmin)
        raw_pmm = _weighted_avg(pmm_vals, w_rain)
        raw_pop = _weighted_avg(pop_vals, w_rain)

        try:
            lead_i = (datetime.date.fromisoformat(d_str) - today_date).days
        except ValueError:
            lead_i = 1
        use_models = m0_by_t if lead_i <= 0 else m1_by_t

        pred_res = predict_day_from_smap(use_models, smap, d_str, lead_days=max(0, lead_i), dist_km=dist_km)
        final_tmax = pred_res["tmax"] if pred_res["tmax"] is not None else raw_tmax
        final_tmin = pred_res["tmin"] if pred_res["tmin"] is not None else raw_tmin
        if final_tmax is not None and final_tmin is not None and final_tmin > final_tmax:
            final_tmin = final_tmax

        if pred_res["rain_prob"] is not None:
            final_pop_exact = int(round(pred_res["rain_prob"]))
            final_pop = int(round(max(0.0, min(100.0, pred_res["rain_prob"])) / 10.0) * 10)
        elif raw_pop is not None:
            final_pop_exact = int(round(raw_pop))
            final_pop = int(round(max(0.0, min(100.0, raw_pop)) / 10.0) * 10)
        elif raw_pmm is not None:
            est = min(90.0, raw_pmm * 25.0)
            final_pop_exact = int(round(est))
            final_pop = int(round(est / 10.0) * 10)
        else:
            final_pop_exact = None
            final_pop = None

        if raw_tmax is not None and final_tmax is not None and raw_tmin is not None and final_tmin is not None:
            daily_bias_by_date[d_str] = 0.5 * ((final_tmax - raw_tmax) + (final_tmin - raw_tmin))
        else:
            daily_bias_by_date[d_str] = 0.0

        fallback_wx = _weighted_weather_daily_ja(wcode_vals, w_rain, daily_rain_mm=raw_pmm)
        wd_avg = _weighted_circular_deg(wd_vals, w_temp)
        ws_avg = _weighted_avg(ws_vals, w_temp)
        wind_str = f"{_deg_to_dir16(wd_avg) or ''} {ws_avg:.1f}m/s".strip() if ws_avg is not None else None

        daily_info[d_str] = {
            "dataAvailable": True,
            "weather": fallback_wx,
            "high": int(round(final_tmax)) if final_tmax is not None else None,
            "low": int(round(final_tmin)) if final_tmin is not None else None,
            "highExact": round(final_tmax, 1) if final_tmax is not None else None,
            "lowExact": round(final_tmin, 1) if final_tmin is not None else None,
            "highErr": pred_res["tmax_err"],
            "lowErr": pred_res["tmin_err"],
            "rainProb": final_pop,
            "rainProbExact": final_pop_exact,
            "wind": wind_str,
            "confidence": pred_res["confidence"],
            "spread_tmax": pred_res["spread_tmax"],
        }

        if d_str == today_str:
            today_spread = pred_res["spread_tmax"]
            today_confidence = pred_res["confidence"]
            today_tmax_err = pred_res["tmax_err"]
            today_tmin_err = pred_res["tmin_err"]

    # 2) Hourly（10日分すべて解析して日別複合天気＆6時間確率に活用、アプリ出力は現在時刻基準の固定48時間）
    h_times = hourly_raw.get("time") or []
    now_hour_dt = now_jst.replace(minute=0, second=0, microsecond=0)
    now_hour_str = now_hour_dt.strftime("%Y-%m-%dT%H:00")
    hourly_by_ts: dict[str, dict] = {}
    current_out = None
    block_pops: dict[str, list[list[float]]] = {
        today_str: [[], [], [], []],
        tomorrow_str: [[], [], [], []],
    }
    day_hours_map: dict[str, list[tuple[int, str, float]]] = {}
    day_raw_max_pop: dict[str, float] = {}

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

        if not (t_vals or pmm_vals or pop_vals or wc_vals):
            continue

        raw_t = _weighted_avg(t_vals, w_temp)
        bias = daily_bias_by_date.get(d_str, 0.0)
        cal_t = round(raw_t + bias, 1) if raw_t is not None else None
        raw_pmm_h = _weighted_avg(pmm_vals, w_rain)
        cal_mm = round(max(0.0, raw_pmm_h), 1) if raw_pmm_h is not None else None
        raw_pop_h = _weighted_avg(pop_vals, w_rain)
        if raw_pop_h is None and cal_mm is not None:
            raw_pop_h = min(90.0, cal_mm * 35.0) if cal_mm >= 0.1 else 0.0
        if raw_pop_h is not None:
            raw_pop_clamped = max(0.0, min(100.0, float(raw_pop_h)))
            prev_max = day_raw_max_pop.get(d_str)
            day_raw_max_pop[d_str] = raw_pop_clamped if prev_max is None else max(prev_max, raw_pop_clamped)
        else:
            raw_pop_clamped = None
        cal_ws = round(_weighted_avg(ws_vals, w_temp), 1) if ws_vals else None
        cal_wd = _deg_to_dir16(_weighted_circular_deg(wd_vals, w_temp))
        cal_hum = int(round(_weighted_avg(hum_vals, w_temp))) if hum_vals else None
        cal_pres = round(_weighted_avg(pres_vals, w_temp), 1) if pres_vals else None

        # 1時間天気は必ず単体天気（晴れ/くもり/雨/雪など）
        wx_hourly = _weighted_weather_hourly_ja(wc_vals, w_rain, rain_mm=cal_mm)
        if wx_hourly:
            day_hours_map.setdefault(d_str, []).append((hh, wx_hourly, cal_mm or 0.0))

        if d_str in block_pops and raw_pop_clamped is not None:
            b_idx = min(3, hh // 6)
            block_pops[d_str][b_idx].append(raw_pop_clamped)

        # 重要度S3: 現在時刻に完全一致するデータのみ現在値として採用（未来の気温を現在値に流用しない）
        if ts == now_hour_str:
            current_out = {
                "temp": cal_t,
                "humidity": float(cal_hum) if cal_hum is not None else None,
                "pressure": cal_pres,
                "wind": cal_ws,
                "weather": wx_hourly,
            }

        hourly_by_ts[ts] = {
            "time": ts,
            "weather": wx_hourly,
            "temp": cal_t,
            "rainMm": cal_mm,
            "pop": raw_pop_clamped,
            "wind": cal_ws,
            "windDir": cal_wd,
            "humidity": cal_hum,
        }

    # 2b) 重要度S3 + S2 + B1: 48時間予報を現在時刻基準で常に固定生成（完全欠損時も48件のnull枠を保持）
    hourly_out = []
    for h_off in range(48):
        slot_ts = (now_hour_dt + datetime.timedelta(hours=h_off)).strftime("%Y-%m-%dT%H:00")
        pt = hourly_by_ts.get(slot_ts)
        if pt is None:
            hourly_out.append({
                "time": slot_ts,
                "weather": None,
                "temp": None,
                "rainMm": None,
                "pop": None,
                "wind": None,
                "windDir": None,
                "humidity": None,
            })
        else:
            d_str = slot_ts[:10]
            d_pop = (daily_info.get(d_str) or {}).get("rainProb")
            pt_copy = dict(pt)
            pt_copy["pop"] = _calibrate_hourly_pop_to_daily(pt["pop"], day_raw_max_pop.get(d_str), d_pop)
            hourly_out.append(pt_copy)

    # 3) 今日明日 + 週間10日を組み立て（時間別推移から複合天気を生成＆6時間確率を日別確率に整合較正）
    cur_block = min(3, now_jst.hour // 6)
    weekly_out = []
    overview_days = []

    for d_str in d_dates:
        info = daily_info.get(d_str)
        if not info:
            continue

        # 時間別推移から「雨のち晴れ」「曇一時雨」「晴時々曇」などの自然な日別天気を生成
        compound_wx = _summarize_day_weather_from_hourly(day_hours_map.get(d_str) or [])
        day_wx = compound_wx or info["weather"]

        if d_str >= today_str:
            weekly_out.append({
                "date": d_str,
                "weather": day_wx,
                "high": info["high"],
                "low": info["low"],
                "pop": info["rainProb"],
                "dataAvailable": info["dataAvailable"],
            })

        if d_str in (today_str, tomorrow_str):
            blocks = block_pops.get(d_str) or [[], [], [], []]
            cal_precip = _calibrate_6h_blocks_to_daily(
                blocks,
                info["rainProb"],
                is_today=(d_str == today_str),
                cur_block=cur_block,
            )
            overview_days.append({
                "label": "今日" if d_str == today_str else "明日",
                "date": d_str,
                "weather": day_wx,
                "high": info["high"],
                "low": info["low"],
                "highExact": info["highExact"],
                "lowExact": info["lowExact"],
                "highErr": info["highErr"],
                "lowErr": info["lowErr"],
                "rainProb": info["rainProb"],
                "rainProbExact": info["rainProbExact"],
                "precip": cal_precip,
                "precipLabels": ["00-06", "06-12", "12-18", "18-24"],
                "wind": info["wind"],
                "dataAvailable": info["dataAvailable"],
            })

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
            "location": f"ソラクラベAI ({nearest['name']}モデル {stage})",
            "current": current_out,
            "days": overview_days,
        },
        "hourly": {
            "location": f"ソラクラベAI ({nearest['name']}モデル {stage})",
            "stepHours": 1,
            "points": hourly_out,
        },
        "weekly": weekly_out,
        "activeModels": active_summary,
        "scoreboard": {
            "cityName": nearest["name"],
            "days": 30,
            "leadDays": selected_live_lead,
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
