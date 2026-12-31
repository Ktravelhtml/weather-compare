import datetime
import json
import os
import sys
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from zoneinfo import ZoneInfo

from collector import (
    bootstrap_history,
    collect_amedas_for_date,
    collect_snapshots,
    sanitize_invalid_live_records,
    score_date,
)
from config import CITIES, CITY_BY_ID, DB_PATH, DOMESTIC_SOURCES, GLOBAL_MODELS, SOURCE_LABELS
from db import get_conn, init_db
from forecaster import build_ai_full
from trainer import generate_predictions, train_all_cities

JST = ZoneInfo("Asia/Tokyo")
PORT = int(os.environ.get("AI_PORT", "8090"))
PRIVATE_AI_ENABLED = os.environ.get("PRIVATE_AI_FORECAST_ENABLED", "true").lower() not in ("0", "false", "no")

_job_lock = threading.Lock()
_last_ran: dict[str, str] = {}


def _has_job_errors(res) -> bool:
    """取得予定件数と実績を比較し、一部都市欠損・国内3社全滅・予測生成0件を確実に検知する。"""
    if not isinstance(res, dict):
        return False
    if res.get("error"):
        return True
    errs = res.get("errors")
    if isinstance(errs, list) and len(errs) > 0:
        return True

    expected_cities = len(CITIES)
    # アメダス日次取得: 11都市未満は部分失敗
    if "obs_date" in res and "saved" in res:
        if int(res.get("saved", 0)) < expected_cities:
            return True

    # スナップショット + AI予報生成
    snap = res.get("snap")
    if isinstance(snap, dict):
        if snap.get("errors"):
            return True
        exp_dom = expected_cities * len(DOMESTIC_SOURCES)
        exp_glob = expected_cities * len(GLOBAL_MODELS)
        total_dom = int(snap.get("saved_domestic", 0)) + int(snap.get("preserved_domestic", 0))
        total_glob = int(snap.get("saved_global", 0)) + int(snap.get("preserved_global", 0))
        if total_dom < exp_dom:
            return True
        if total_glob < exp_glob:
            return True
    pred = res.get("pred")
    if isinstance(pred, dict):
        total_ok = int(pred.get("generated", 0)) + int(pred.get("preserved_existing", 0))
        if total_ok < expected_cities:
            return True
    return False


def _serialize_job_summary(res) -> str:
    """重要度A(運用ログ): 1000文字で途中切断せず、常に妥当な JSON 文字列として保存する。"""
    raw = json.dumps(res, ensure_ascii=False)
    if len(raw) <= 32768:
        return raw
    compact = {
        "truncated": True,
        "originalLength": len(raw),
        "keys": list(res.keys()) if isinstance(res, dict) else None,
        "preview": raw[:2000],
    }
    return json.dumps(compact, ensure_ascii=False)


def _run_job(name: str, fn):
    if not _job_lock.acquire(blocking=False):
        return {"skipped": "busy"}
    started = datetime.datetime.now(JST).isoformat(timespec="seconds")
    try:
        res = fn()
        finished = datetime.datetime.now(JST).isoformat(timespec="seconds")
        status = "partial" if _has_job_errors(res) else "ok"
        with get_conn(DB_PATH) as conn:
            conn.execute(
                "INSERT INTO job_runs (job_name, started_at, finished_at, status, summary) VALUES (?, ?, ?, ?, ?)",
                (name, started, finished, status, _serialize_job_summary(res)),
            )
        print(f"[job:{name}] {status} {res}", flush=True)
        return res
    except Exception as e:
        finished = datetime.datetime.now(JST).isoformat(timespec="seconds")
        with get_conn(DB_PATH) as conn:
            conn.execute(
                "INSERT INTO job_runs (job_name, started_at, finished_at, status, summary) VALUES (?, ?, ?, 'error', ?)",
                (name, started, finished, _serialize_job_summary({"error": str(e)})),
            )
        print(f"[job:{name}] ERROR {e}", flush=True)
        return {"error": str(e)}
    finally:
        _job_lock.release()


def _already_ran_today(job_name: str, ymd: str) -> bool:
    if _last_ran.get(job_name) == ymd:
        return True
    try:
        with get_conn(DB_PATH) as conn:
            row = conn.execute(
                "SELECT 1 FROM job_runs WHERE job_name = ? AND status = 'ok' AND started_at LIKE ? LIMIT 1",
                (job_name, f"{ymd}%"),
            ).fetchone()
            if row:
                _last_ran[job_name] = ymd
                return True
    except Exception:
        pass
    return False


_last_attempt_ts: dict[str, float] = {}


def _can_retry(job_name: str, cooldown_sec: float = 300.0) -> bool:
    return (time.time() - _last_attempt_ts.get(job_name, 0.0)) >= cooldown_sec


def _scheduler_loop():
    """Asia/Tokyo スケジューラ（仕様書 4 章準拠・DB永続化＆自動リカバリ付き）:
    - 毎日 00:30〜02:30 JST: 気象庁アメダス前日実測取得 + 答え合わせ
    - 毎日 06:30〜08:30 JST: 7ソース当日スナップショット(lead_days=0) + AI予報生成
    - 毎日 18:30〜20:30 JST: 7ソース翌日スナップショット(lead_days=1) + AI予報生成
    - 毎週日曜 03:00〜05:00 JST: Shadow 再学習 -> 直近30日改善時のみ Active 自動昇格
    ※ 部分失敗(partial)時は5分クールダウン後に同一ウィンドウ内で自動再試行する。
    """
    while True:
        try:
            now = datetime.datetime.now(JST)
            ymd = now.strftime("%Y-%m-%d")
            mins = now.hour * 60 + now.minute

            if 30 <= mins <= 150 and not _already_ran_today("amedas_and_score", ymd) and _can_retry("amedas_and_score"):
                _last_attempt_ts["amedas_and_score"] = time.time()
                yesterday = now.date() - datetime.timedelta(days=1)
                res = _run_job("amedas_and_score", lambda: collect_amedas_for_date(yesterday))
                if "skipped" not in res and not _has_job_errors(res):
                    _last_ran["amedas_and_score"] = ymd

            if 390 <= mins <= 510 and not _already_ran_today("snapshot_lead0", ymd) and _can_retry("snapshot_lead0"):
                _last_attempt_ts["snapshot_lead0"] = time.time()
                def _j0():
                    s = collect_snapshots(lead_days=0)
                    p = generate_predictions(lead_days=0)
                    return {"snap": s, "pred": p}
                res = _run_job("snapshot_lead0", _j0)
                if "skipped" not in res and not _has_job_errors(res):
                    _last_ran["snapshot_lead0"] = ymd

            if 1110 <= mins <= 1230 and not _already_ran_today("snapshot_lead1", ymd) and _can_retry("snapshot_lead1"):
                _last_attempt_ts["snapshot_lead1"] = time.time()
                def _j1():
                    s = collect_snapshots(lead_days=1)
                    p = generate_predictions(lead_days=1)
                    return {"snap": s, "pred": p}
                res = _run_job("snapshot_lead1", _j1)
                if "skipped" not in res and not _has_job_errors(res):
                    _last_ran["snapshot_lead1"] = ymd

            if now.weekday() == 6 and 180 <= mins <= 300 and not _already_ran_today("weekly_train", ymd) and _can_retry("weekly_train"):
                _last_attempt_ts["weekly_train"] = time.time()
                res = _run_job("weekly_train", train_all_cities)
                if "skipped" not in res and not _has_job_errors(res):
                    _last_ran["weekly_train"] = ymd
        except Exception as e:
            print(f"[scheduler] error: {e}", flush=True)
        time.sleep(20)


def _get_ai_forecast(city_id: str) -> dict:
    city = CITY_BY_ID.get(city_id) or CITY_BY_ID["amagasaki"]
    if not PRIVATE_AI_ENABLED:
        return {
            "enabled": False,
            "city": {"id": city["id"], "name": city["name"]},
            "message": "PRIVATE_AI_FORECAST_ENABLED=false のため独自AI予報は非表示です",
            "forecasts": [],
        }

    today = datetime.datetime.now(JST).date()
    tomorrow = today + datetime.timedelta(days=1)

    with get_conn(DB_PATH) as conn:
        forecasts = []
        for target_d, lead_days, label in ((today, 0, "今日"), (tomorrow, 1, "明日")):
            pr = conn.execute(
                "SELECT * FROM ai_predictions WHERE city_id = ? AND target_date = ? AND lead_days = ?",
                (city["id"], target_d.isoformat(), lead_days),
            ).fetchone()
            if not pr:
                continue
            forecasts.append({
                "label": label,
                "targetDate": pr["target_date"],
                "leadDays": pr["lead_days"],
                "stage": pr["stage"],
                "predTmax": pr["pred_tmax"],
                "predTmaxErr": pr["pred_tmax_err"],
                "predTmin": pr["pred_tmin"],
                "predTminErr": pr["pred_tmin_err"],
                "predRainProb": pr["pred_rain_prob"],
                "confidence": pr["confidence"],
                "modelWeights": json.loads(pr["weights_json"] or "{}"),
                "generatedAt": pr["generated_at"],
            })

        active_models = [
            {
                "target": r["target"],
                "leadDays": r["lead_days"],
                "stage": r["stage"],
                "valMae": r["val_mae"],
                "valBrier": r["val_brier"],
                "trainSamples": r["train_samples"],
                "valSamples": r["val_samples"],
                "trainedAt": r["trained_at"],
                "weights": json.loads(r["weights_json"] or "{}"),
            }
            for r in conn.execute(
                "SELECT * FROM model_versions WHERE city_id = ? AND is_active = 1 ORDER BY lead_days, target",
                (city["id"],),
            ).fetchall()
        ]

    return {
        "enabled": True,
        "legalNotice": "個人・家族内の非公開利用限定（気象業務法配慮）",
        "city": {"id": city["id"], "name": city["name"], "stationId": city["station_id"]},
        "forecasts": forecasts,
        "activeModels": active_models,
    }


def _query_score_table(conn, table: str, city_id: str, lead_days: int, since: str) -> list[dict]:
    rows = conn.execute(
        f"""
        SELECT
            source_id,
            COUNT(*) as n_days,
            AVG(abs_err_tmax) as mae_tmax,
            AVG(abs_err_tmin) as mae_tmin,
            AVG(rain_hit) as rain_hit_rate,
            AVG(brier_score) as avg_brier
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
    ranking.sort(key=lambda x: (x["maeTmax"] is None, 99.0 if x["maeTmax"] is None else x["maeTmax"]))
    return ranking


def _get_scoreboard(city_id: str, days: int = 30, lead_days: int = 1) -> dict:
    city = CITY_BY_ID.get(city_id) or CITY_BY_ID["amagasaki"]
    days = max(7, min(365, days))
    since = (datetime.datetime.now(JST).date() - datetime.timedelta(days=days)).isoformat()

    with get_conn(DB_PATH) as conn:
        live_ranking = _query_score_table(conn, "daily_scores", city["id"], lead_days, since)
        backtest_ranking = _query_score_table(conn, "backtest_scores", city["id"], lead_days, since)
        live_ai_days = conn.execute(
            "SELECT COUNT(*) FROM daily_scores WHERE city_id = ? AND lead_days = ? AND source_id = 'ai_blend' AND target_date >= ?",
            (city["id"], lead_days, since),
        ).fetchone()[0]
        ranking_mode = "live" if live_ai_days >= 7 else "backtest"

        # 週次推移（実運用 daily_scores のみ）
        weekly_rows = conn.execute(
            """
            SELECT
                strftime('%Y-W%W', target_date) as week,
                source_id,
                AVG(abs_err_tmax) as mae_tmax,
                AVG(brier_score) as avg_brier
            FROM daily_scores
            WHERE city_id = ? AND lead_days = ? AND target_date >= ?
              AND source_id IN ('ai_blend', 'weathernews', 'yahoo', 'tenki', 'jma_seamless', 'ecmwf_ifs025')
            GROUP BY week, source_id
            ORDER BY week ASC
            """,
            (city["id"], lead_days, since),
        ).fetchall()
        weekly = [
            {
                "week": r["week"],
                "sourceId": r["source_id"],
                "maeTmax": round(r["mae_tmax"], 2) if r["mae_tmax"] is not None else None,
                "brierScore": round(r["avg_brier"], 4) if r["avg_brier"] is not None else None,
            }
            for r in weekly_rows
        ]

        obs_count = conn.execute(
            "SELECT COUNT(*) FROM amedas_observations WHERE city_id = ?", (city["id"],)
        ).fetchone()[0]
        dom_snap_count = conn.execute(
            "SELECT COUNT(DISTINCT target_date) FROM forecast_snapshots WHERE city_id = ? AND is_bootstrap = 0 AND source_id IN ('weathernews','yahoo','tenki')",
            (city["id"],),
        ).fetchone()[0]
        train_row = conn.execute(
            "SELECT train_samples FROM model_versions WHERE city_id = ? AND target = 'tmax' AND lead_days = ? AND is_active = 1 ORDER BY id DESC LIMIT 1",
            (city["id"], lead_days),
        ).fetchone()
        train_samples = int(train_row["train_samples"]) if train_row else 0

    return {
        "city": {"id": city["id"], "name": city["name"], "stationId": city["station_id"]},
        "days": days,
        "leadDays": lead_days,
        "since": since,
        "rankingMode": ranking_mode,
        "liveSampleDays": live_ai_days,
        "trainSamples": train_samples,
        "totalObsDays": obs_count,
        "domesticLoggedDays": dom_snap_count,
        "ranking": live_ranking if ranking_mode == "live" else backtest_ranking,
        "liveRanking": live_ranking,
        "backtestRanking": backtest_ranking,
        "weeklyTrend": weekly,
    }


def _get_status() -> dict:
    with get_conn(DB_PATH) as conn:
        snaps = conn.execute("SELECT COUNT(*) FROM forecast_snapshots").fetchone()[0]
        dom_snaps = conn.execute("SELECT COUNT(*) FROM forecast_snapshots WHERE is_bootstrap = 0 AND source_id IN ('weathernews','yahoo','tenki')").fetchone()[0]
        obs = conn.execute("SELECT COUNT(*) FROM amedas_observations").fetchone()[0]
        scores = conn.execute("SELECT COUNT(*) FROM daily_scores").fetchone()[0]
        active = conn.execute("SELECT COUNT(*) FROM model_versions WHERE is_active = 1").fetchone()[0]
        preds = conn.execute("SELECT COUNT(*) FROM ai_predictions").fetchone()[0]
        recent_jobs = [
            dict(r) for r in conn.execute(
                "SELECT job_name, started_at, finished_at, status, summary FROM job_runs ORDER BY id DESC LIMIT 10"
            ).fetchall()
        ]
    return {
        "ok": True,
        "privateAiEnabled": PRIVATE_AI_ENABLED,
        "counts": {
            "forecast_snapshots": snaps,
            "domestic_snapshots": dom_snaps,
            "amedas_observations": obs,
            "daily_scores": scores,
            "active_models": active,
            "ai_predictions": preds,
        },
        "recentJobs": recent_jobs,
    }


class Handler(BaseHTTPRequestHandler):
    def _send(self, code: int, obj: dict):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        parsed = urllib.parse.urlparse(self.path)
        qs = urllib.parse.parse_qs(parsed.query)
        city = (qs.get("city") or ["amagasaki"])[0]

        if parsed.path == "/health":
            return self._send(200, {"ok": True})
        if parsed.path == "/status":
            return self._send(200, _get_status())
        if parsed.path == "/ai-forecast":
            return self._send(200, _get_ai_forecast(city))
        if parsed.path == "/ai-full":
            if not PRIVATE_AI_ENABLED:
                return self._send(200, {"enabled": False, "message": "PRIVATE_AI_FORECAST_ENABLED=false"})
            lat_s = (qs.get("lat") or [None])[0]
            lon_s = (qs.get("lon") or [None])[0]
            city_q = (qs.get("city") or [None])[0]
            try:
                lat_v = float(lat_s) if lat_s is not None else None
                lon_v = float(lon_s) if lon_s is not None else None
                return self._send(200, build_ai_full(lat_v, lon_v, city_q))
            except Exception as e:
                return self._send(502, {"enabled": False, "error": str(e)})
        if parsed.path == "/scoreboard":
            days = int((qs.get("days") or ["30"])[0])
            lead = int((qs.get("lead") or ["1"])[0])
            return self._send(200, _get_scoreboard(city, days=days, lead_days=lead))
        return self._send(404, {"error": "Not Found"})

    def log_message(self, format, *args):
        pass


def main():
    init_db(DB_PATH)
    if len(sys.argv) > 1:
        cmd = sys.argv[1]
        if cmd == "bootstrap":
            days = int(sys.argv[2]) if len(sys.argv) > 2 else 365
            city_ids = [x.strip() for x in sys.argv[3].split(",") if x.strip()] if len(sys.argv) > 3 and sys.argv[3] != "all" else None
            skip_s1 = (len(sys.argv) > 4 and sys.argv[4] == "skip_s1")
            print(json.dumps(_run_job("bootstrap", lambda: bootstrap_history(days=days, city_ids=city_ids, chunk_days=30, skip_s1=skip_s1)), ensure_ascii=False, indent=2))
            return
        if cmd == "sanitize":
            print(json.dumps(_run_job("sanitize", sanitize_invalid_live_records), ensure_ascii=False, indent=2))
            return
        if cmd == "snapshot":
            ld = int(sys.argv[2]) if len(sys.argv) > 2 else 0
            print(json.dumps(_run_job(f"manual_snap_{ld}", lambda: {
                "snap": collect_snapshots(lead_days=ld),
                "pred": generate_predictions(lead_days=ld),
            }), ensure_ascii=False, indent=2))
            return
        if cmd == "amedas":
            d = datetime.datetime.now(JST).date() - datetime.timedelta(days=1)
            print(json.dumps(_run_job("manual_amedas", lambda: collect_amedas_for_date(d)), ensure_ascii=False, indent=2))
            return
        if cmd == "train":
            print(json.dumps(_run_job("manual_train", train_all_cities), ensure_ascii=False, indent=2))
            return
        if cmd == "predict":
            print(json.dumps(_run_job("manual_predict", lambda: {
                "lead0": generate_predictions(lead_days=0),
                "lead1": generate_predictions(lead_days=1),
            }), ensure_ascii=False, indent=2))
            return
        if cmd == "status":
            print(json.dumps(_get_status(), ensure_ascii=False, indent=2))
            return

    t = threading.Thread(target=_scheduler_loop, daemon=True)
    t.start()
    print(f"sorakurabe-ai listening on :{PORT} (private_ai={PRIVATE_AI_ENABLED})", flush=True)
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()


if __name__ == "__main__":
    main()
