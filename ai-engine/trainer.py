import datetime
import json
import math
import pickle
from zoneinfo import ZoneInfo

import numpy as np
from sklearn.linear_model import LogisticRegression, Ridge
from sklearn.preprocessing import StandardScaler

from collector import _is_valid_sealed_timestamp
from config import ALL_SOURCES, CITIES, DB_PATH, DOMESTIC_SOURCES, GLOBAL_MODELS
from db import get_conn

JST = ZoneInfo("Asia/Tokyo")

try:
    import lightgbm as lgb
    HAS_LGBM = True
except Exception:
    HAS_LGBM = False


def _doy_sincos(date_str: str) -> tuple[float, float]:
    d = datetime.date.fromisoformat(date_str)
    doy = d.timetuple().tm_yday
    ang = 2.0 * math.pi * doy / 365.25
    return math.sin(ang), math.cos(ang)


def _load_dataset(conn, city_id: str, lead_days: int) -> list[dict]:
    obs_rows = conn.execute(
        "SELECT * FROM amedas_observations WHERE city_id = ? ORDER BY obs_date ASC",
        (city_id,),
    ).fetchall()
    if not obs_rows:
        return []
    snaps = conn.execute(
        "SELECT * FROM forecast_snapshots WHERE city_id = ? AND lead_days = ?",
        (city_id, lead_days),
    ).fetchall()
    by_date: dict[str, dict] = {}
    for s in snaps:
        # 重要度S4: 実運用(is_bootstrap=0)スナップショットは学習時にも発表時刻を検証し事後・遅延データを除外
        if not s["is_bootstrap"] and not _is_valid_sealed_timestamp(s["issued_at"], s["target_date"], lead_days):
            continue
        by_date.setdefault(s["target_date"], {})[s["source_id"]] = dict(s)

    records = []
    for o in obs_rows:
        d = o["obs_date"]
        smap = by_date.get(d)
        if not smap:
            continue
        records.append({
            "date": d,
            "obs_tmax": o["obs_tmax"],
            "obs_tmin": o["obs_tmin"],
            "obs_rain_1mm": o["obs_rain_1mm"],
            "obs_precip_sum": o["obs_precip_sum"],
            "snaps": smap,
        })
    return records


def _count_domestic_days(records: list[dict]) -> int:
    return sum(
        1 for r in records
        if any(s in r["snaps"] and not r["snaps"][s].get("is_bootstrap") for s in DOMESTIC_SOURCES)
    )


def _build_features_for_record(smap: dict, date_str: str, target: str, feature_sources: list[str]) -> tuple[np.ndarray | None, dict]:
    """欠損ソースがある場合は同種ソースの平均で安全補完し、特徴量ベクトルを作る。
    ※ 重要(降水特徴量の意味統一):
       - GLOBAL_MODELS (世界4モデル): 学習時・予測時ともに必ず precip_mm (対数スケール 0..1) を使用し、
         precip_prob を混在させない（学習時と予測時の入力意味ズレを完全防止）。
       - DOMESTIC_SOURCES (国内3社): 必ず precip_prob / 100.0 (0..1) を使用。
    """
    present: dict[str, float] = {}
    global_vals: list[float] = []
    dom_vals: list[float] = []

    for src in feature_sources:
        s = smap.get(src)
        if not s:
            continue
        if target == "tmax":
            v = s.get("tmax")
        elif target == "tmin":
            v = s.get("tmin")
        else:
            if src in GLOBAL_MODELS:
                pmm = s.get("precip_mm")
                v = min(1.0, math.log1p(max(0.0, float(pmm))) / math.log1p(25.0)) if pmm is not None else None
            else:
                pprob = s.get("precip_prob")
                v = max(0.0, min(1.0, float(pprob) / 100.0)) if pprob is not None else None
        if v is not None:
            fv = float(v)
            present[src] = fv
            if src in GLOBAL_MODELS:
                global_vals.append(fv)
            else:
                dom_vals.append(fv)

    all_vals = global_vals + dom_vals
    if not all_vals:
        return None, {}

    mean_all = float(np.mean(all_vals))
    mean_global = float(np.mean(global_vals)) if global_vals else mean_all
    mean_dom = float(np.mean(dom_vals)) if dom_vals else mean_global
    std_v = float(np.std(all_vals)) if len(all_vals) > 1 else 0.0
    sin_d, cos_d = _doy_sincos(date_str)

    feats = []
    for src in feature_sources:
        if src in present:
            feats.append(present[src])
        elif target == "rain":
            feats.append(mean_global if src in GLOBAL_MODELS else mean_dom)
        else:
            feats.append(mean_all)
    feats.extend([mean_all, std_v, sin_d, cos_d])
    return np.array(feats, dtype=np.float64), present


def compute_confidence(
    tmax_spread: float | None,
    rain_prob_spread: float | None,
    n_models: int,
) -> str:
    """最高気温のばらつき・雨予報のばらつき・利用可能モデル数から信頼度(high/medium/low)を判定。"""
    if n_models < 3:
        return "low"
    if tmax_spread is not None and tmax_spread > 2.2:
        return "low"
    if rain_prob_spread is not None and rain_prob_spread > 35.0:
        return "low"
    if (
        n_models >= 4
        and tmax_spread is not None
        and tmax_spread <= 0.9
        and (rain_prob_spread is None or rain_prob_spread <= 15.0)
    ):
        return "high"
    return "medium"


def predict_day_from_smap(
    models_by_target: dict[str, dict],
    smap: dict,
    date_str: str,
    lead_days: int = 0,
    dist_km: float = 0.0,
) -> dict:
    """採点用(generate_predictions)とアプリ表示用(forecaster.py)で完全共通の1日予測コア。
    - 学習済み Active モデルがあれば Ridge/Logistic (+ v3 LightGBM) で予測
    - 学習地点から 80km 超離れた地点や lead_days >= 2 の週間先ではバイアス補正を安全に減衰
    - 学習済みモデルが無い場合は pred_tmax_err / pred_tmin_err を None とし固定値を偽装しない
    """
    out: dict = {
        "tmax": None,
        "tmax_err": None,
        "tmin": None,
        "tmin_err": None,
        "rain_prob": None,
        "confidence": "low",
        "spread_tmax": None,
        "spread_rain": None,
        "weights": {},
        "version_ids": {},
        "stage": "v1",
    }

    # 距離減衰 & 週間リードタイム減衰
    dist_alpha = 1.0 if dist_km <= 80.0 else max(0.35, 1.0 - (dist_km - 80.0) / 400.0)
    lead_alpha = 1.0 if lead_days <= 1 else max(0.25, math.exp(-(lead_days - 1) / 3.0))
    cal_alpha = dist_alpha * lead_alpha

    tmax_spread = None
    rain_spread = None
    # 有効な予測値を持つモデル数のみを厳密カウント（中身が空のキーは数えない）
    valid_model_count = sum(
        1 for s in smap.values()
        if isinstance(s, dict) and any(s.get(k) is not None for k in ("tmax", "tmin", "precip_mm", "precip_prob"))
    )
    tmax_valid_count = 0

    for target in ("tmax", "tmin", "rain"):
        m = models_by_target.get(target)
        if not m or not m.get("artifact"):
            continue
        feats = m["features"]
        art = m["artifact"]
        x, present = _build_features_for_record(smap, date_str, target, feats)
        if x is None:
            continue
        xs = art["scaler"].transform(x.reshape(1, -1))
        weights_m = m.get("weights") or {}

        if art["kind"] == "reg":
            pred = float(art["linear"].predict(xs)[0])
            if art.get("lgb") is not None:
                pred = 0.6 * pred + 0.4 * float(art["lgb"].predict(x.reshape(1, -1))[0])

            # 距離/週間減衰が 1.0 未満のときのみ重み付き生アンサンブル平均へ安全ブレンド
            if cal_alpha < 0.999 and present:
                wsum = sum(max(0.01, float(weights_m.get(k, 1.0 / len(present)))) for k in present)
                raw_avg = sum(max(0.01, float(weights_m.get(k, 1.0 / len(present)))) * v for k, v in present.items()) / wsum
                pred = cal_alpha * pred + (1.0 - cal_alpha) * raw_avg

            out[target] = round(pred, 1)
            out[f"{target}_err"] = round(max(0.5, float(art.get("residual_std", 1.2))), 1)
            if target == "tmax":
                tmax_valid_count = len(present)
                if len(present) >= 2:
                    tmax_spread = round(float(np.std(list(present.values()))), 2)
        else:
            prob = float(art["linear"].predict_proba(xs)[0, 1])
            if art.get("lgb") is not None:
                prob = 0.6 * prob + 0.4 * float(art["lgb"].predict_proba(x.reshape(1, -1))[0, 1])
            out["rain_prob"] = round(max(0.0, min(100.0, prob * 100.0)), 0)
            # 雨のばらつき: 各ソースの確率表現 (0..100%) の標準偏差
            rain_pcts = []
            for src, s in smap.items():
                if not isinstance(s, dict):
                    continue
                if s.get("precip_prob") is not None:
                    rain_pcts.append(float(s["precip_prob"]))
                elif s.get("precip_mm") is not None:
                    mm = float(s["precip_mm"])
                    rain_pcts.append(85.0 if mm >= 3.0 else (65.0 if mm >= 1.0 else (35.0 if mm >= 0.3 else 10.0)))
            if len(rain_pcts) >= 2:
                rain_spread = round(float(np.std(rain_pcts)), 1)

        out["version_ids"][target] = m.get("id")
        out["weights"][target] = weights_m
        out["stage"] = m.get("stage", "v1")

    if out["tmax"] is not None and out["tmin"] is not None and out["tmin"] > out["tmax"]:
        out["tmin"] = out["tmax"]

    effective_n = tmax_valid_count if tmax_valid_count > 0 else valid_model_count
    out["spread_tmax"] = tmax_spread
    out["spread_rain"] = rain_spread
    out["confidence"] = compute_confidence(tmax_spread, rain_spread, effective_n)
    return out


def _has_domestic_real(record: dict) -> bool:
    return any(
        s in record["snaps"] and not record["snaps"][s].get("is_bootstrap")
        for s in DOMESTIC_SOURCES
    )


def _fit_and_eval_target(records: list[dict], target: str, stage: str, feature_sources: list[str]):
    """時間順ホールドアウト（直近30日を未見テスト）で学習・評価を行う。"""
    # v2/v3 で国内3サイト実データが十分ある場合、ブートストラップ行による希釈を防ぐ
    use_records = records
    if stage in ("v2", "v3"):
        dom_only = [r for r in records if _has_domestic_real(r)]
        if len(dom_only) >= 60:
            use_records = dom_only

    X_list, y_list, d_list, is_dom_list = [], [], [], []
    y_key = "obs_tmax" if target == "tmax" else ("obs_tmin" if target == "tmin" else "obs_rain_1mm")
    for r in use_records:
        y = r.get(y_key)
        if y is None:
            continue
        x, _ = _build_features_for_record(r["snaps"], r["date"], target, feature_sources)
        if x is None:
            continue
        X_list.append(x)
        y_list.append(float(y))
        d_list.append(r["date"])
        is_dom_list.append(_has_domestic_real(r))

    n = len(X_list)
    if n < 20:
        return None

    X = np.vstack(X_list)
    y = np.array(y_list, dtype=np.float64)

    val_n = min(30, max(10, n // 5))
    split = n - val_n
    X_tr, y_tr = X[:split], y[:split]
    X_va, y_va = X[split:], y[split:]

    # 時間減衰重み（v2/v3: 直近60日 & 国内3サイト実測あり行を重視）
    if stage in ("v2", "v3"):
        age_days = np.arange(split - 1, -1, -1, dtype=np.float64)
        sample_w = np.exp(-age_days / 60.0)
        sample_w = np.maximum(sample_w, 0.2)
        dom_boost = np.array([4.0 if f else 1.0 for f in is_dom_list[:split]], dtype=np.float64)
        sample_w = sample_w * dom_boost
    else:
        sample_w = np.ones(split, dtype=np.float64)

    scaler = StandardScaler()
    X_tr_s = scaler.fit_transform(X_tr)
    X_va_s = scaler.transform(X_va)

    if target in ("tmax", "tmin"):
        linear_model = Ridge(alpha=5.0)
        linear_model.fit(X_tr_s, y_tr, sample_weight=sample_w)
        pred_lin = linear_model.predict(X_va_s)

        lgb_model = None
        if stage == "v3" and HAS_LGBM and split >= 180:
            lgb_model = lgb.LGBMRegressor(
                n_estimators=120, learning_rate=0.05, num_leaves=15,
                subsample_for_bin=2000, verbose=-1,
            )
            lgb_model.fit(X_tr, y_tr, sample_weight=sample_w)
            pred_va = 0.6 * pred_lin + 0.4 * lgb_model.predict(X_va)
        else:
            pred_va = pred_lin

        val_mae = float(np.mean(np.abs(pred_va - y_va)))
        val_brier = None
        val_preds = {d_list[split + i]: float(pred_va[i]) for i in range(val_n)}

        # ソースごとの相対信頼重み（正の寄与を優先して可視化）
        raw_coefs = linear_model.coef_[:len(feature_sources)]
        pos_coefs = np.maximum(0.0, raw_coefs)
        coefs = pos_coefs if float(np.sum(pos_coefs)) > 1e-6 else np.abs(raw_coefs)
        csum = float(np.sum(coefs))
        weights_norm = {
            s: round(float(c / csum), 3) if csum > 0 else round(1.0 / len(feature_sources), 3)
            for s, c in zip(feature_sources, coefs)
        }
        artifact = {
            "kind": "reg",
            "scaler": scaler,
            "linear": linear_model,
            "lgb": lgb_model,
            "residual_std": float(np.std(pred_va - y_va)),
        }
    else:
        if len(np.unique(y_tr)) < 2:
            return None
        try:
            clf = LogisticRegression(alpha=2.0, max_iter=500)
        except TypeError:
            clf = LogisticRegression(C=0.5, max_iter=500)
        clf.fit(X_tr_s, y_tr.astype(int), sample_weight=sample_w)
        prob_lin = clf.predict_proba(X_va_s)[:, 1]

        lgb_model = None
        if stage == "v3" and HAS_LGBM and split >= 180:
            lgb_model = lgb.LGBMClassifier(
                n_estimators=120, learning_rate=0.05, num_leaves=15, verbose=-1,
            )
            lgb_model.fit(X_tr, y_tr.astype(int), sample_weight=sample_w)
            prob_va = 0.6 * prob_lin + 0.4 * lgb_model.predict_proba(X_va)[:, 1]
        else:
            prob_va = prob_lin

        val_brier = float(np.mean((prob_va - y_va) ** 2))
        val_mae = None
        val_preds = {d_list[split + i]: float(prob_va[i]) for i in range(val_n)}

        raw_coefs = clf.coef_[0][:len(feature_sources)]
        pos_coefs = np.maximum(0.0, raw_coefs)
        coefs = pos_coefs if float(np.sum(pos_coefs)) > 1e-6 else np.abs(raw_coefs)
        csum = float(np.sum(coefs))
        weights_norm = {
            s: round(float(c / csum), 3) if csum > 0 else round(1.0 / len(feature_sources), 3)
            for s, c in zip(feature_sources, coefs)
        }
        artifact = {
            "kind": "clf",
            "scaler": scaler,
            "linear": clf,
            "lgb": lgb_model,
        }

    return {
        "stage": stage,
        "features": feature_sources,
        "weights_norm": weights_norm,
        "train_samples": int(split),
        "val_samples": int(val_n),
        "val_mae": round(val_mae, 4) if val_mae is not None else None,
        "val_brier": round(val_brier, 4) if val_brier is not None else None,
        "artifact_blob": pickle.dumps(artifact),
        "val_dates": (d_list[split], d_list[-1]),
        "val_preds": val_preds,
    }


def _eval_existing_on_window(blob: bytes, feature_sources: list[str], records: list[dict], target: str, val_start: str, val_end: str) -> float | None:
    try:
        art = pickle.loads(blob)
    except Exception:
        return None
    y_key = "obs_tmax" if target == "tmax" else ("obs_tmin" if target == "tmin" else "obs_rain_1mm")
    errs = []
    for r in records:
        if not (val_start <= r["date"] <= val_end):
            continue
        y = r.get(y_key)
        if y is None:
            continue
        x, _ = _build_features_for_record(r["snaps"], r["date"], target, feature_sources)
        if x is None:
            continue
        xs = art["scaler"].transform(x.reshape(1, -1))
        if art["kind"] == "reg":
            p = float(art["linear"].predict(xs)[0])
            if art.get("lgb") is not None:
                p = 0.6 * p + 0.4 * float(art["lgb"].predict(x.reshape(1, -1))[0])
            errs.append(abs(p - float(y)))
        else:
            p = float(art["linear"].predict_proba(xs)[0, 1])
            if art.get("lgb") is not None:
                p = 0.6 * p + 0.4 * float(art["lgb"].predict_proba(x.reshape(1, -1))[0, 1])
            errs.append((p - float(y)) ** 2)
    return float(np.mean(errs)) if errs else None


def train_all_cities(db_path: str = DB_PATH, force_promote: bool = False) -> dict:
    """全11都市×(tmax,tmin,rain)×(lead 0,1) のShadowモデルを学習し、
    直近30日未見ホールドアウトで現行Activeより改善した場合のみ自動昇格させる。
    """
    now_str = datetime.datetime.now(JST).isoformat(timespec="seconds")
    promoted = 0
    kept = 0
    skipped = 0

    with get_conn(db_path) as conn:
        for city in CITIES:
            cid = city["id"]
            for lead_days in (0, 1):
                records = _load_dataset(conn, cid, lead_days)
                if len(records) < 20:
                    skipped += 3
                    continue
                dom_days = _count_domestic_days(records)
                if dom_days >= 180 and HAS_LGBM:
                    stage = "v3"
                    feats = ALL_SOURCES
                elif dom_days >= 30:
                    stage = "v2"
                    feats = ALL_SOURCES
                else:
                    stage = "v1"
                    feats = GLOBAL_MODELS

                val_preds_by_target: dict[str, dict[str, float]] = {}
                for target in ("tmax", "tmin", "rain"):
                    res = _fit_and_eval_target(records, target, stage, feats)
                    if res is None:
                        skipped += 1
                        continue
                    val_preds_by_target[target] = res.get("val_preds") or {}

                    active_row = conn.execute(
                        """
                        SELECT * FROM model_versions
                        WHERE city_id = ? AND target = ? AND lead_days = ? AND is_active = 1
                        ORDER BY id DESC LIMIT 1
                        """,
                        (cid, target, lead_days),
                    ).fetchone()

                    should_promote = False
                    note = ""
                    if active_row is None or force_promote:
                        should_promote = True
                        note = "initial_active" if active_row is None else "force_promote"
                    else:
                        old_feats = json.loads(active_row["features_json"])
                        old_metric = _eval_existing_on_window(
                            active_row["artifact_blob"], old_feats, records, target,
                            res["val_dates"][0], res["val_dates"][1],
                        )
                        new_metric = res["val_brier"] if target == "rain" else res["val_mae"]
                        if old_metric is None or (new_metric is not None and new_metric < old_metric - 1e-4):
                            should_promote = True
                            note = f"improved {old_metric:.4f}->{new_metric:.4f}" if old_metric is not None else "no_old_metric"
                        else:
                            note = f"kept active {old_metric:.4f} vs shadow {new_metric:.4f}"

                    if should_promote:
                        conn.execute(
                            "UPDATE model_versions SET is_active = 0 WHERE city_id = ? AND target = ? AND lead_days = ? AND is_active = 1",
                            (cid, target, lead_days),
                        )
                        promoted += 1
                    else:
                        kept += 1

                    conn.execute(
                        """
                        INSERT INTO model_versions
                        (city_id, target, lead_days, stage, features_json, weights_json,
                         artifact_blob, train_samples, val_samples, val_mae, val_brier,
                         is_active, promoted_note, trained_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        (
                            cid, target, lead_days, res["stage"],
                            json.dumps(res["features"], ensure_ascii=False),
                            json.dumps(res["weights_norm"], ensure_ascii=False),
                            res["artifact_blob"],
                            res["train_samples"], res["val_samples"],
                            res["val_mae"], res["val_brier"],
                            1 if should_promote else 0, note, now_str,
                        ),
                    )

                # 直近30日未見ホールドアウト（リークゼロ）の ai_blend 検証成績は
                # 実運用 daily_scores とは完全分離した backtest_scores テーブルにのみ保存する
                obs_by_d = {r["date"]: r for r in records}
                val_dates_all = set()
                for mp in val_preds_by_target.values():
                    val_dates_all.update(mp.keys())
                for d_str in sorted(val_dates_all):
                    obs = obs_by_d.get(d_str)
                    if not obs:
                        continue
                    ptmax = val_preds_by_target.get("tmax", {}).get(d_str)
                    ptmin = val_preds_by_target.get("tmin", {}).get(d_str)
                    prain = val_preds_by_target.get("rain", {}).get(d_str)
                    ae_max = round(abs(ptmax - obs["obs_tmax"]), 3) if (ptmax is not None and obs["obs_tmax"] is not None) else None
                    ae_min = round(abs(ptmin - obs["obs_tmin"]), 3) if (ptmin is not None and obs["obs_tmin"] is not None) else None
                    hit = None
                    brier = None
                    if prain is not None and obs["obs_rain_1mm"] is not None:
                        hit = 1 if (1 if prain >= 0.5 else 0) == int(obs["obs_rain_1mm"]) else 0
                        brier = round((prain - float(obs["obs_rain_1mm"])) ** 2, 4)
                    conn.execute(
                        """
                        INSERT INTO backtest_scores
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
                        (cid, d_str, lead_days, ae_max, ae_min, prain, hit, brier),
                    )

    return {"promoted": promoted, "kept": kept, "skipped": skipped, "trained_at": now_str}


def generate_predictions(lead_days: int, target_date: datetime.date | None = None, db_path: str = DB_PATH) -> dict:
    """保存済みスナップショットから Active モデルで独自AI予報を生成して封印保存する。
    ※ 重要(改ざん・事後リーク防止):
       - 過去日付（target_date < today、または lead_days>=1 で target_date <= today）への事後予測は
         正式封印テーブル ai_predictions には書き込まない。
       - すでに正式封印済みの (city_id, target_date, lead_days) が存在する場合、
         元の予報は絶対に上書きせず、再計算結果のみ ai_prediction_revisions に別履歴保存する。
    """
    now_jst = datetime.datetime.now(JST)
    today_jst = now_jst.date()
    if target_date is None:
        target_date = today_jst + datetime.timedelta(days=lead_days)
    target_str = target_date.isoformat()
    gen_at = now_jst.isoformat(timespec="seconds")

    # 事後予測ガード
    is_retroactive = (target_date < today_jst) or (lead_days >= 1 and target_date <= today_jst)
    if is_retroactive:
        return {
            "target_date": target_str,
            "lead_days": lead_days,
            "generated": 0,
            "skipped_retroactive": True,
        }

    # 重要度A2: 保存時にも採点時と同一の _is_valid_sealed_timestamp を検証
    # 当日午前9時以降の実行は正式封印テーブル(ai_predictions)へ書き込まず再計算履歴のみ保存する
    is_valid_seal_window = _is_valid_sealed_timestamp(gen_at, target_str, lead_days)

    generated = 0
    preserved_existing = 0
    revision_only = 0

    with get_conn(db_path) as conn:
        for city in CITIES:
            cid = city["id"]
            snaps = conn.execute(
                "SELECT * FROM forecast_snapshots WHERE city_id = ? AND target_date = ? AND lead_days = ?",
                (cid, target_str, lead_days),
            ).fetchall()
            if not snaps:
                continue
            smap = {s["source_id"]: dict(s) for s in snaps}

            models_by_target = {}
            for target in ("tmax", "tmin", "rain"):
                m = conn.execute(
                    """
                    SELECT * FROM model_versions
                    WHERE city_id = ? AND target = ? AND lead_days = ? AND is_active = 1
                    ORDER BY id DESC LIMIT 1
                    """,
                    (cid, target, lead_days),
                ).fetchone()
                if not m:
                    continue
                models_by_target[target] = {
                    "id": m["id"],
                    "stage": m["stage"],
                    "features": json.loads(m["features_json"]),
                    "weights": json.loads(m["weights_json"]),
                    "artifact": pickle.loads(m["artifact_blob"]),
                }

            pred_res = predict_day_from_smap(models_by_target, smap, target_str, lead_days=lead_days, dist_km=0.0)
            if pred_res["tmax"] is None and pred_res["tmin"] is None and pred_res["rain_prob"] is None:
                continue

            existing = conn.execute(
                "SELECT 1 FROM ai_predictions WHERE city_id = ? AND target_date = ? AND lead_days = ?",
                (cid, target_str, lead_days),
            ).fetchone()

            if existing or not is_valid_seal_window:
                # 正式発表済み または 午前9時締切超過: ai_predictions には書き込まず履歴テーブルのみ記録
                note = "recalc_preserved_sealed" if existing else "late_after_deadline_revision_only"
                conn.execute(
                    """
                    INSERT INTO ai_prediction_revisions
                    (city_id, target_date, lead_days, model_version_ids_json,
                     pred_tmax, pred_tmax_err, pred_tmin, pred_tmin_err,
                     pred_rain_prob, confidence, weights_json, stage, generated_at, note)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        cid, target_str, lead_days, json.dumps(pred_res["version_ids"]),
                        pred_res["tmax"], pred_res["tmax_err"],
                        pred_res["tmin"], pred_res["tmin_err"],
                        pred_res["rain_prob"], pred_res["confidence"],
                        json.dumps(pred_res["weights"], ensure_ascii=False), pred_res["stage"], gen_at, note,
                    ),
                )
                if existing:
                    preserved_existing += 1
                else:
                    revision_only += 1
            else:
                conn.execute(
                    """
                    INSERT OR IGNORE INTO ai_predictions
                    (city_id, target_date, lead_days, model_version_ids_json,
                     pred_tmax, pred_tmax_err, pred_tmin, pred_tmin_err,
                     pred_rain_prob, confidence, weights_json, stage, generated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        cid, target_str, lead_days, json.dumps(pred_res["version_ids"]),
                        pred_res["tmax"], pred_res["tmax_err"],
                        pred_res["tmin"], pred_res["tmin_err"],
                        pred_res["rain_prob"], pred_res["confidence"],
                        json.dumps(pred_res["weights"], ensure_ascii=False), pred_res["stage"], gen_at,
                    ),
                )
                generated += 1

    return {
        "target_date": target_str,
        "lead_days": lead_days,
        "generated": generated,
        "preserved_existing": preserved_existing,
        "revision_only": revision_only,
        "late_after_deadline": not is_valid_seal_window,
    }
