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

_CACHE_TTL = 900.0  # 15分キャッシュ（緯度経度0.02°グリッド・Open-Meteoレート制限緩和）
_STALE_FALLBACK_TTL = 7200.0  # Open-Meteo一時障害時は同日2時間以内のキャッシュへフォールバックして502を防止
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


def _summarize_day_weather_from_hourly(
    day_hours: list[tuple[int, str, float]],
    daily_rain_mm: float | None = None,
    daily_pop: int | None = None,
) -> str | None:
    """1日の時間別推移 [(hour, single_weather_ja, rain_mm), ...] を構造化イベントとして解析し、
    時系列順に矛盾のない日別天気文字列を生成する（文字列置換パッチを完全廃止）。
    - 取得時間数不足(<12h)、午前/午後片側欠損、または部分欠損(<22h)かつ日別降水量と大きく矛盾する場合は
      None を返し日別モデル(_weighted_weather_daily_ja)の判定を優先する（重要度A1/S3）。
    - 全24時間の雷雨・雪・有意な雨を発生時刻順に構造化し、主要天気＋補足天気として
      時系列順序と全イベントの保持を保証する（重要度S1/S2/S3）。
    """
    if not day_hours:
        return None

    sorted_hours = sorted(day_hours, key=lambda x: x[0])
    distinct_hours = {h for h, _, _ in sorted_hours}
    has_am_cov = any(h < 12 for h in distinct_hours)
    has_pm_cov = any(h >= 12 for h in distinct_hours)
    if len(distinct_hours) < 12 or not (has_am_cov and has_pm_cov):
        return None

    # 重要度A1: 1〜23時間の部分欠損(len < 24)で日別>=5mmに対し時間別<25%、
    # または24時間揃っていても日別>=15mmに対し時間別積算が10%未満(例: 日別60mm vs 時間別2.4mm)の場合は日別モデルを優先
    hourly_rain_sum = sum(max(0.0, float(mm or 0.0)) for _, _, mm in sorted_hours)
    if daily_rain_mm is not None:
        if len(distinct_hours) < 24 and daily_rain_mm >= 5.0 and hourly_rain_sum < daily_rain_mm * 0.25:
            return None
        if daily_rain_mm >= 15.0 and hourly_rain_sum < max(0.5, daily_rain_mm * 0.10):
            return None

    def _hour_kind(w: str | None, mm: float) -> str:
        if w and "雷" in w:
            return "雷雨"
        b = _bucket_basic(w) or "くもり"
        if b == "雪":
            return "雪"
        if b == "雨" or mm >= 0.5:
            return "雨"
        return b

    classified = [(h, _hour_kind(w, float(mm or 0.0)), float(mm or 0.0)) for (h, w, mm) in sorted_hours]
    daytime = [x for x in classified if 6 <= x[0] <= 21]
    use = daytime if len(daytime) >= 4 else classified
    am = [x for x in use if x[0] < 12]
    pm = [x for x in use if x[0] >= 12]

    def dominant(seg: list[tuple[int, str, float]]) -> str | None:
        if not seg:
            return None
        counts: dict[str, int] = {}
        thunder_hrs = 0
        rain_hrs = 0
        snow_hrs = 0
        for _, k, _ in seg:
            if k == "雷雨":
                thunder_hrs += 1
                rain_hrs += 1
                counts["雷雨"] = counts.get("雷雨", 0) + 1
            elif k == "雪":
                snow_hrs += 1
                counts["雪"] = counts.get("雪", 0) + 1
            elif k == "雨":
                rain_hrs += 1
                counts["雨"] = counts.get("雨", 0) + 1
            else:
                counts[k] = counts.get(k, 0) + 1
        n = len(seg)
        if snow_hrs >= max(2, n * 0.35):
            return "雪"
        if thunder_hrs >= max(2, n * 0.35):
            return "雷雨"
        if rain_hrs >= max(2, n * 0.40):
            return "雷雨" if thunder_hrs >= 1 else "雨"
        return max(counts.items(), key=lambda kv: kv[1])[0]

    am_dom = dominant(am)
    pm_dom = dominant(pm)
    all_dom = dominant(use)

    # 1) 日中の主要天気（base）を構築
    is_two_phase = bool(am_dom and pm_dom and am_dom != pm_dom)
    if is_two_phase:
        base = f"{am_dom}のち{pm_dom}"
    else:
        dom = am_dom or pm_dom or all_dom
        if not dom:
            return None
        n_use = len(use)
        sun_hrs = sum(1 for _, k, _ in use if k == "晴れ")
        cloud_hrs = sum(1 for _, k, _ in use if k == "くもり")
        rain_like_hrs = sum(1 for _, k, _ in use if k in ("雨", "雷雨"))
        if dom == "晴れ" and cloud_hrs >= max(2, n_use * 0.25) and rain_like_hrs == 0:
            base = "晴時々曇"
        elif dom == "くもり" and sun_hrs >= max(2, n_use * 0.25) and rain_like_hrs == 0:
            base = "曇時々晴"
        elif dom == "雨" and rain_like_hrs <= max(3, int(n_use * 0.35)):
            base = "曇時々雨"
        elif dom == "雨" and sun_hrs >= 3:
            base = "雨時々晴"
        else:
            base = dom

    # 2) 全24時間から連続する時間区間ごとに重要イベント（雷雨・雪・雨）を抽出（重要度S2: 再発生を分離保持）
    events: list[dict] = []
    cur_ev: dict | None = None
    for h, k, mm in classified:
        if k in ("雷雨", "雪", "雨"):
            if cur_ev is not None and cur_ev["kind"] == k and (h - cur_ev["last_h"]) <= 2:
                cur_ev["last_h"] = h
                cur_ev["hrs"] += 1
                cur_ev["tot_mm"] += mm
                cur_ev["hours"].append(h)
            else:
                if cur_ev is not None:
                    events.append(cur_ev)
                cur_ev = {
                    "kind": k,
                    "first_h": h,
                    "last_h": h,
                    "hrs": 1,
                    "tot_mm": mm,
                    "hours": [h],
                }
        else:
            if cur_ev is not None:
                events.append(cur_ev)
                cur_ev = None
    if cur_ev is not None:
        events.append(cur_ev)

    # 有意性フィルタ: 雷雨・雪は1時間でも重要。雨は日中/深夜1時間以上・早朝2時間以上・または1.0mm以上で重要
    sig_events: list[dict] = []
    for ev in events:
        if ev["kind"] in ("雷雨", "雪"):
            sig_events.append(ev)
        else:
            in_day_or_late = any(h >= 6 for h in ev["hours"])
            if in_day_or_late or ev["hrs"] >= 2 or ev["tot_mm"] >= 1.0:
                sig_events.append(ev)

    def _has_kind_token(wx: str, kind: str) -> bool:
        """重要度S1: 普通雨の判定で雪や雷雨を普通雨の代替とみなさない（独立イベント保持）。"""
        if kind == "雷雨":
            return "雷" in wx
        if kind == "雪":
            return "雪" in wx
        return "雨" in wx.replace("雷雨", "")

    def _event_covered_by_base(ev: dict) -> bool:
        k = ev["kind"]
        if not _has_kind_token(base, k):
            return False
        if is_two_phase:
            # 「am_domのちpm_dom」: 午前主体の雨のあとに晴れて夜遅く再び雨になるケースを区別する
            if am_dom == k and ev["first_h"] < 12:
                return True
            if pm_dom == k and ev["last_h"] >= 12:
                return True
            return False
        return True

    def _time_prefix(first_h: int, last_h: int) -> str:
        if last_h <= 5:
            return "早朝"
        if first_h >= 22:
            return "夜遅く"
        if first_h >= 18:
            return "夜"
        if last_h <= 11:
            return "午前"
        if first_h >= 12:
            return "午後"
        return "一時"

    missing = [ev for ev in sig_events if not _event_covered_by_base(ev)]
    if not missing:
        return base

    # 3) 構造化イベントを時系列順に統合（文字列置換は一切行わない）
    base_has_precip = any(tok in base for tok in ("雨", "雪", "雷"))
    # 単一イベントで base が晴れ/くもり系のみの場合は自然な日本語1語に統合
    if not base_has_precip and len(missing) == 1:
        ev = missing[0]
        if ev["last_h"] <= 5:
            return f"{ev['kind']}のち{pm_dom or am_dom or '晴れ'}"
        if ev["first_h"] >= 22:
            return f"{am_dom or pm_dom or 'くもり'}のち{ev['kind']}"
        if base in ("晴れ", "くもり"):
            return f"{base}一時{ev['kind']}"

    head = base
    rest = list(missing)
    # 早朝イベントが先頭で base にその種類が含まれていない場合、「早朝イベントのちbase」に統合
    if not is_two_phase and rest and rest[0]["last_h"] <= 5 and not _has_kind_token(head, rest[0]["kind"]):
        first_ev = rest.pop(0)
        head = f"{first_ev['kind']}のち{head}"

    supplements: list[str] = []
    seen_period_kinds: set[tuple[str, str]] = set()
    emitted_kinds_before: dict[str, int] = {}
    if is_two_phase:
        if am_dom in ("雨", "雪", "雷雨"):
            emitted_kinds_before[am_dom] = 11
    elif head in ("雨", "雪", "雷雨"):
        emitted_kinds_before[head] = 11

    for ev in rest:
        k = ev["kind"]
        tp = _time_prefix(ev["first_h"], ev["last_h"])
        if (tp, k) in seen_period_kinds:
            continue
        seen_period_kinds.add((tp, k))
        # 「再び」は同じ種類の天気がより早い時間帯にすでに発生していた場合のみ使用
        is_recurrence = (k in emitted_kinds_before and ev["first_h"] > emitted_kinds_before[k])
        if is_recurrence:
            label = f"{tp}再び{k}" if tp != "一時" else f"再び{k}"
        elif tp == "一時":
            label = f"一時{k}"
        elif _has_kind_token(head, k):
            # 例: 「雨のち雪」に対して早朝にも雪がある場合 → 「早朝も雪」と自然な日本語にする
            label = f"{tp}も{k}"
        else:
            label = f"{tp}{k}"
        if label not in supplements:
            supplements.append(label)
        emitted_kinds_before[k] = max(emitted_kinds_before.get(k, -1), ev["last_h"])

    if not supplements:
        return head
    return f"{head} {'・'.join(supplements)}"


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
    stale_hit = None
    with _cache_lock:
        hit = _om_cache.get(key)
        if hit:
            if now - hit[0] < _CACHE_TTL:
                return hit[1]
            if now - hit[0] < _STALE_FALLBACK_TTL:
                stale_hit = hit[1]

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
    last_err = None
    data = None
    for attempt in range(2):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=8) as r:
                data = json.loads(r.read().decode("utf-8"))
            break
        except Exception as e:
            last_err = e
            if attempt == 0:
                time.sleep(0.8)

    if data is None:
        if stale_hit is not None:
            print(f"[forecaster] Open-Meteo transient error ({last_err}); serving stale same-day cache for {key}", flush=True)
            return stale_hit
        raise last_err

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


_MAX_PRECIP_SCALE = 3.5
_MIN_SIGNAL_POP = 10.0


def _compute_precip_scale(raw_day_max: float | None, daily_pop: int | None) -> tuple[float | None, bool]:
    """1時間・6時間・日別の共通較正スケールを算出（重要度A1: 極端な比例拡大を防止）。
    Returns: (scale, is_unknown_timing)
    - 元予報の最大値が 0% または 10%未満(例: 1%) かつ日別AI確率 >= 30% の場合、
      あるいは拡大倍率が 3.5倍を超える場合は時間帯の根拠が乏しいため時間帯不明 (None, True) を返す。
    """
    if daily_pop is None:
        return 1.0, False
    if raw_day_max is None or raw_day_max <= 0.0:
        if daily_pop >= 30:
            return None, True
        return 0.0, False
    ratio = float(daily_pop) / float(raw_day_max)
    if daily_pop >= 30 and (raw_day_max < _MIN_SIGNAL_POP or ratio > _MAX_PRECIP_SCALE):
        return None, True
    return min(_MAX_PRECIP_SCALE, ratio), False


def _calibrate_6h_blocks_to_daily(
    raw_blocks: list[list[float]],
    daily_pop: int | None,
    is_today: bool,
    cur_block: int,
) -> list[int | None]:
    """日別AI降水確率と6時間ブロック確率を全時間軸で整合させる（重要度S2/S3/A1/A2）。
    - 時間別データが全時間帯欠損なら [None, None, None, None] を返す
    - 当日終了済み時間帯の雨を未来の0%時間帯へ再配分しない（全4ブロックの最大値でスケール算出）
    - 1%を80%へ拡大するような極端な比例拡大を禁止し、根拠不足時は時間帯不明(None)とする
    - max(6h_blocks) <= daily_pop を保証する
    """
    all_block_maxes: list[float | None] = [
        max(raw_blocks[bi]) if raw_blocks[bi] else None for bi in range(4)
    ]
    valid_all = [v for v in all_block_maxes if v is not None]
    if not valid_all:
        return [None, None, None, None]

    full_day_max = max(valid_all)
    scale, is_unknown = _compute_precip_scale(full_day_max, daily_pop)

    out: list[int | None] = []
    for bi in range(4):
        if is_today and bi < cur_block:
            out.append(None)
            continue
        v = all_block_maxes[bi]
        if v is None or is_unknown or scale is None:
            out.append(None)
            continue
        if daily_pop is None:
            out.append(int(round(max(0.0, min(100.0, v)) / 10.0) * 10))
            continue
        scaled = v * scale
        rounded = int(round(max(0.0, min(float(daily_pop), scaled)) / 10.0) * 10)
        out.append(rounded)
    return out


def _calibrate_hourly_pop_to_daily(raw_pop: float | None, raw_day_max: float | None, daily_pop: int | None) -> int | None:
    """重要度S2/A1: 1時間降水確率も6時間ブロックと完全同一の _compute_precip_scale で較正する。"""
    if raw_pop is None:
        return None
    scale, is_unknown = _compute_precip_scale(raw_day_max, daily_pop)
    if is_unknown or scale is None:
        return None
    if daily_pop is None:
        return int(round(max(0.0, min(100.0, raw_pop)) / 10.0) * 10)
    scaled = raw_pop * scale
    return int(round(max(0.0, min(float(daily_pop), scaled)) / 10.0) * 10)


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
            "rawRainMm": raw_pmm,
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
        # 欠損・日別降水量矛盾時は None が返り日別モデル判定(info["weather"])へフォールバック
        compound_wx = _summarize_day_weather_from_hourly(
            day_hours_map.get(d_str) or [],
            daily_rain_mm=info.get("rawRainMm"),
            daily_pop=info.get("rainProb"),
        )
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
