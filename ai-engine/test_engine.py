import datetime
import json
import os
import tempfile
import unittest
import warnings
from unittest.mock import patch

import numpy as np

from app import _has_job_errors, _query_score_table, _serialize_job_summary
from collector import (
    _fetch_amedas_day,
    _get_json_with_retry,
    _is_valid_sealed_timestamp,
    _pick_day_entry,
    bootstrap_history,
    collect_snapshots,
    sanitize_invalid_live_records,
    score_date,
)
from config import ALL_SOURCES, CITIES, GLOBAL_MODELS
from db import get_conn, init_db
from forecaster import (
    _calibrate_6h_blocks_to_daily,
    _calibrate_hourly_pop_to_daily,
    _dom_cache,
    _fetch_domestic_smap,
    _summarize_day_weather_from_hourly,
    _weighted_weather_daily_ja,
    _wmo_to_ja_hourly,
    build_ai_full,
)
from trainer import (
    _build_features_for_record,
    _load_dataset,
    compute_confidence,
    generate_predictions,
    predict_day_from_smap,
    train_all_cities,
)


class TestAstraAuditFixes(unittest.TestCase):
    # --- 既存5件の回帰テスト維持 ---

    def test_s4_rain_feature_no_train_serve_skew(self):
        """重要度S: 世界4モデルは precip_prob の有無で降水特徴量が変わらないこと"""
        smap_train = {m: {"precip_mm": 1.0} for m in GLOBAL_MODELS}
        smap_live = {m: {"precip_mm": 1.0, "precip_prob": 80.0} for m in GLOBAL_MODELS}

        x_tr, p_tr = _build_features_for_record(smap_train, "2026-12-30", "rain", GLOBAL_MODELS)
        x_lv, p_lv = _build_features_for_record(smap_live, "2026-12-30", "rain", GLOBAL_MODELS)

        self.assertIsNotNone(x_tr)
        self.assertTrue(np.allclose(x_tr, x_lv), f"Train/serve skew detected: {x_tr} vs {x_lv}")
        self.assertAlmostEqual(p_tr["jma_seamless"], np.log1p(1.0) / np.log1p(25.0), places=5)

        smap_v2 = dict(smap_live)
        smap_v2["weathernews"] = {"precip_prob": 70.0}
        smap_v2["yahoo"] = {"precip_prob": 60.0}
        smap_v2["tenki"] = {"precip_prob": 80.0}
        _, p_v2 = _build_features_for_record(smap_v2, "2026-12-30", "rain", ALL_SOURCES)
        self.assertAlmostEqual(p_v2["weathernews"], 0.70, places=5)
        self.assertAlmostEqual(p_v2["jma_seamless"], np.log1p(1.0) / np.log1p(25.0), places=5)

    def test_a1_amedas_missing_data_guard(self):
        """重要度A(A4): 気温1件・降水0件は拒否。4時間欠測かつ1mm未満は「雨なし」と断定せず None にすること"""
        fake_block = {"20261230120000": {"temp": [11.0, 0]}}
        with patch("collector._get_json", return_value=fake_block):
            res = _fetch_amedas_day("62051", datetime.date(2026, 12, 30))
        self.assertIsNone(res)

        # 20時間すべて0mm・4時間欠測 → 1mm未満なので rain_1mm は None（雨なしと断定しない！）
        block_20h_dry = {}
        for hh in range(1, 21):
            for mm in (0, 10, 20, 30, 40, 50):
                ts = f"20261230{hh:02d}{mm:02d}00"
                row = {"temp": [12.0, 0]}
                if mm == 0:
                    row["precipitation1h"] = [0.0, 0]
                block_20h_dry[ts] = row
        with patch("collector._get_json", side_effect=lambda url, timeout=12: block_20h_dry if "_00.json" in url else {}):
            res2 = _fetch_amedas_day("62051", datetime.date(2026, 12, 30))
        self.assertIsNotNone(res2)
        self.assertIsNotNone(res2["obs_tmax"])
        self.assertIsNone(res2["obs_precip_sum"])
        self.assertIsNone(res2["obs_rain_1mm"])

        # 20時間しか無いが合計2.5mm降っている → 雨あり(1)だけは確定、総降水量は不完全なので None
        block_20h_wet = dict(block_20h_dry)
        block_20h_wet["20261230100000"] = {"temp": [12.0, 0], "precipitation1h": [2.5, 0]}
        with patch("collector._get_json", side_effect=lambda url, timeout=12: block_20h_wet if "_00.json" in url else {}):
            res3 = _fetch_amedas_day("62051", datetime.date(2026, 12, 30))
        self.assertEqual(res3["obs_rain_1mm"], 1)
        self.assertIsNone(res3["obs_precip_sum"])

    def test_a2_confidence_low_and_rain_spread(self):
        """重要度A: 極端な気温差・雨予報割れ・有効モデル2件以下で low になること"""
        extreme_spread = float(np.std([0.0, 10.0, 20.0, 30.0]))
        self.assertEqual(compute_confidence(extreme_spread, 5.0, 4), "low")
        self.assertEqual(compute_confidence(0.3, 45.0, 4), "low")
        self.assertEqual(compute_confidence(0.5, 10.0, 4), "high")
        self.assertEqual(compute_confidence(0.2, 5.0, 2), "low")

    def test_s1_backtest_vs_live_separation_and_zero_mae_sort(self):
        """重要度S: 過去検証スコアは backtest_scores のみ、0.00℃ MAE が1位になること"""
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test.db")
            init_db(db_path)

            base = datetime.date(2026, 11, 1)
            with get_conn(db_path) as conn:
                for i in range(40):
                    d = (base + datetime.timedelta(days=i)).isoformat()
                    rain = 1 if i % 4 == 0 else 0
                    conn.execute(
                        """
                        INSERT INTO amedas_observations
                        (city_id, obs_date, station_id, obs_tmax, obs_tmin, obs_precip_sum, obs_rain_1mm, source_kind, fetched_at)
                        VALUES ('amagasaki', ?, '62051', ?, ?, ?, ?, 'jma_daily_s1', '2026-12-30T00:00:00+09:00')
                        """,
                        (d, 15.0 + (i % 5), 6.0 + (i % 3), 5.0 if rain else 0.0, rain),
                    )
                    for gm in GLOBAL_MODELS:
                        conn.execute(
                            """
                            INSERT INTO forecast_snapshots
                            (city_id, target_date, lead_days, source_id, issued_at, tmax, tmin, precip_mm, is_bootstrap)
                            VALUES ('amagasaki', ?, 1, ?, '2026-12-30T00:00:00+09:00', ?, ?, ?, 1)
                            """,
                            (d, gm, 15.2 + (i % 5), 6.1 + (i % 3), 4.0 if rain else 0.0),
                        )

            train_all_cities(db_path=db_path)

            with get_conn(db_path) as conn:
                live_ai = conn.execute("SELECT COUNT(*) FROM daily_scores WHERE source_id = 'ai_blend'").fetchone()[0]
                bt_ai = conn.execute("SELECT COUNT(*) FROM backtest_scores WHERE source_id = 'ai_blend'").fetchone()[0]
                self.assertEqual(live_ai, 0)
                self.assertGreater(bt_ai, 0)

                conn.execute(
                    "INSERT INTO daily_scores (city_id, target_date, lead_days, source_id, abs_err_tmax, abs_err_tmin) VALUES ('amagasaki', '2026-12-30', 1, 'ai_blend', 0.0, 0.0)"
                )
                conn.execute(
                    "INSERT INTO daily_scores (city_id, target_date, lead_days, source_id, abs_err_tmax, abs_err_tmin) VALUES ('amagasaki', '2026-12-30', 1, 'gfs_seamless', 0.5, 0.5)"
                )
                rk = _query_score_table(conn, "daily_scores", "amagasaki", 1, "2026-12-01")
                self.assertEqual(rk[0]["sourceId"], "ai_blend")
                self.assertEqual(rk[0]["maeTmax"], 0.0)

    def test_no_fake_error_band_without_model_and_partial_job_detection(self):
        """重要度A(A3): モデル未学習時は誤差幅 None。一部都市欠損・国内全滅・予測0件を検知すること"""
        res = predict_day_from_smap({}, {}, "2026-12-31", lead_days=1)
        self.assertIsNone(res["tmax_err"])
        self.assertIsNone(res["tmin_err"])
        self.assertEqual(res["confidence"], "low")

        # 11都市中10都市だけ観測成功・エラー記録なし → 部分失敗
        self.assertTrue(_has_job_errors({"obs_date": "2026-12-30", "saved": len(CITIES) - 1, "errors": []}))
        self.assertFalse(_has_job_errors({"obs_date": "2026-12-30", "saved": len(CITIES), "errors": []}))
        # 国内3社全滅・世界モデルのみ成功 → 部分失敗
        self.assertTrue(_has_job_errors({
            "snap": {"saved_domestic": 0, "saved_global": len(CITIES) * 4, "errors": []},
            "pred": {"generated": len(CITIES), "preserved_existing": 0},
        }))
        # AI予報生成0件・世界モデル成功 → 部分失敗
        self.assertTrue(_has_job_errors({
            "snap": {"saved_domestic": len(CITIES) * 3, "saved_global": len(CITIES) * 4, "errors": []},
            "pred": {"generated": 0, "preserved_existing": 0},
        }))
        # 全件正常（既存封印維持含む） → OK
        self.assertFalse(_has_job_errors({
            "snap": {"saved_domestic": len(CITIES) * 3, "saved_global": len(CITIES) * 4, "errors": []},
            "pred": {"generated": 0, "preserved_existing": len(CITIES)},
        }))

    # --- 新規回帰テスト（Astra最終監査 S1〜S3, A1〜A4, B1 + UX） ---

    def test_new_s1_sealed_prediction_immutable_and_retroactive_blocked(self):
        """重要度S1: 正式封印済み ai_predictions は再生成で上書きされず、過去日付の事後予測は拒否・採点除外"""
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_s1.db")
            init_db(db_path)

            # 40日学習して Active モデルを作成
            base = datetime.date(2026, 11, 1)
            with get_conn(db_path) as conn:
                for i in range(40):
                    d = (base + datetime.timedelta(days=i)).isoformat()
                    rain = 1 if i % 4 == 0 else 0
                    conn.execute(
                        "INSERT INTO amedas_observations (city_id, obs_date, station_id, obs_tmax, obs_tmin, obs_precip_sum, obs_rain_1mm, source_kind, fetched_at) VALUES ('amagasaki', ?, '62051', ?, ?, ?, ?, 'jma_daily_s1', '2026-12-30T00:00:00+09:00')",
                        (d, 11.0 + (i % 3), 4.0 + (i % 2), 5.0 if rain else 0.0, rain),
                    )
                    for gm in GLOBAL_MODELS:
                        conn.execute(
                            "INSERT INTO forecast_snapshots (city_id, target_date, lead_days, source_id, issued_at, tmax, tmin, precip_mm, is_bootstrap) VALUES ('amagasaki', ?, 1, ?, '2026-12-30T00:00:00+09:00', ?, ?, ?, 1)",
                            (d, gm, 11.0 + (i % 3), 4.0 + (i % 2), 4.0 if rain else 0.0),
                        )
            train_all_cities(db_path=db_path)

            # 明日の予報を初回封印（入力=11℃）
            tomorrow = datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=9))).date() + datetime.timedelta(days=1)
            t_str = tomorrow.isoformat()
            with get_conn(db_path) as conn:
                for gm in GLOBAL_MODELS:
                    conn.execute(
                        "INSERT INTO forecast_snapshots (city_id, target_date, lead_days, source_id, issued_at, tmax, tmin, precip_mm, is_bootstrap) VALUES ('amagasaki', ?, 1, ?, '2026-12-31T06:00:00+09:00', 11.0, 4.0, 0.0, 0)",
                        (t_str, gm),
                    )
            r1 = generate_predictions(lead_days=1, target_date=tomorrow, db_path=db_path)
            self.assertEqual(r1["generated"], 1)

            with get_conn(db_path) as conn:
                orig_tmax = conn.execute("SELECT pred_tmax FROM ai_predictions WHERE city_id='amagasaki' AND target_date=? AND lead_days=1", (t_str,)).fetchone()[0]
                # 入力データを 29.7℃ に書き換えて再生成
                conn.execute("UPDATE forecast_snapshots SET tmax = 29.7 WHERE city_id='amagasaki' AND target_date=? AND lead_days=1", (t_str,))

            r2 = generate_predictions(lead_days=1, target_date=tomorrow, db_path=db_path)
            self.assertEqual(r2["preserved_existing"], 1)
            with get_conn(db_path) as conn:
                after_tmax = conn.execute("SELECT pred_tmax FROM ai_predictions WHERE city_id='amagasaki' AND target_date=? AND lead_days=1", (t_str,)).fetchone()[0]
                rev_cnt = conn.execute("SELECT COUNT(*) FROM ai_prediction_revisions WHERE city_id='amagasaki' AND target_date=?", (t_str,)).fetchone()[0]
            self.assertEqual(orig_tmax, after_tmax, "Sealed ai_predictions must NOT be overwritten!")
            self.assertEqual(rev_cnt, 1, "Recalculated value should be logged in ai_prediction_revisions")

            # 過去日付への事後予測は拒否される
            yesterday = datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=9))).date() - datetime.timedelta(days=1)
            r_past = generate_predictions(lead_days=1, target_date=yesterday, db_path=db_path)
            self.assertTrue(r_past.get("skipped_retroactive"))

            # 仮に事後タイムスタンプで DB に直接挿入されても score_date は採点から除外する
            y_str = yesterday.isoformat()
            self.assertFalse(_is_valid_sealed_timestamp(f"{y_str}T12:00:00+09:00", y_str, 1))
            self.assertFalse(_is_valid_sealed_timestamp(f"{y_str}T12:00:00+09:00", y_str, 0))
            self.assertTrue(_is_valid_sealed_timestamp("2026-12-30T18:30:00+09:00", "2026-12-31", 1))
            self.assertTrue(_is_valid_sealed_timestamp("2026-12-31T06:30:00+09:00", "2026-12-31", 0))

    def test_new_s2_daily_and_6h_precip_consistency(self):
        """重要度S2: 日別10%なのに0-6時70%のような矛盾が起きず、max(6h) <= daily_pop となること"""
        raw_blocks = [[70.0], [20.0], [40.0], [20.0]]
        cal = _calibrate_6h_blocks_to_daily(raw_blocks, daily_pop=10, is_today=False, cur_block=0)
        self.assertTrue(all(v <= 10 for v in cal if v is not None), f"6h blocks exceeded daily 10%: {cal}")
        self.assertEqual(cal[0], 10)  # 一番降りやすい時間帯が日別確率と一致

        cal90 = _calibrate_6h_blocks_to_daily([[10.0], [50.0], [90.0], [30.0]], daily_pop=90, is_today=False, cur_block=0)
        self.assertEqual(max(cal90), 90)

    def test_new_s3_all_models_missing_no_fake_cloudy_zero(self):
        """重要度S3: 全モデル欠損時は『くもり・0%』を捏造せず None / dataAvailable=False / confidence=low"""
        today_str = datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=9))).date().isoformat()
        empty_om = {
            "daily": {"time": [today_str]},
            "hourly": {"time": [f"{today_str}T12:00"]},
        }
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_s3.db")
            init_db(db_path)
            with patch("forecaster._fetch_open_meteo_ensemble", return_value=empty_om), \
                 patch("forecaster._fetch_domestic_smap", return_value={}):
                res = build_ai_full(34.7336, 135.4064, db_path=db_path)
        self.assertEqual(res["confidence"], "low")
        day0 = res["overview"]["days"][0]
        self.assertFalse(day0["dataAvailable"])
        self.assertIsNone(day0["weather"])
        self.assertIsNone(day0["rainProb"])
        self.assertEqual(day0["precip"], [None, None, None, None])

    def test_new_a1_only_two_valid_models_gives_low_confidence(self):
        """重要度A1: smapに4キーあっても2モデルがNoneなら有効2件として confidence='low' になること"""
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_a1.db")
            init_db(db_path)
            base = datetime.date(2026, 11, 1)
            with get_conn(db_path) as conn:
                for i in range(40):
                    d = (base + datetime.timedelta(days=i)).isoformat()
                    conn.execute(
                        "INSERT INTO amedas_observations (city_id, obs_date, station_id, obs_tmax, obs_tmin, obs_precip_sum, obs_rain_1mm, source_kind, fetched_at) VALUES ('amagasaki', ?, '62051', ?, 4.0, 0.0, 0, 'jma_daily_s1', '2026-12-30T00:00:00+09:00')",
                        (d, 11.0 + (i % 4)),
                    )
                    for gm in GLOBAL_MODELS:
                        conn.execute(
                            "INSERT INTO forecast_snapshots (city_id, target_date, lead_days, source_id, issued_at, tmax, tmin, precip_mm, is_bootstrap) VALUES ('amagasaki', ?, 1, ?, '2026-12-30T00:00:00+09:00', ?, 4.0, 0.0, 1)",
                            (d, gm, 11.0 + (i % 4)),
                        )
            train_all_cities(db_path=db_path)
            with get_conn(db_path) as conn:
                from forecaster import _load_active_models
                models = _load_active_models(conn, "amagasaki")
            m1 = {t: models.get((1, t)) for t in ("tmax", "tmin", "rain")}
            smap_2valid = {
                "jma_seamless": {"tmax": 11.0, "tmin": 4.0, "precip_mm": 0.0},
                "ecmwf_ifs025": {"tmax": 11.0, "tmin": 4.0, "precip_mm": 0.0},
                "gfs_seamless": {"tmax": None, "tmin": None, "precip_mm": None},
                "icon_seamless": {"tmax": None, "tmin": None, "precip_mm": None},
            }
            pred = predict_day_from_smap(m1, smap_2valid, "2026-12-31", lead_days=1)
            self.assertEqual(pred["confidence"], "low", f"Expected low with only 2 valid models, got {pred['confidence']}")

    def test_new_a2_bootstrap_updates_old_bootstrap_only_preserving_live(self):
        """重要度A2: is_bootstrap=1 の旧データは更新し、実運用 is_bootstrap=0 は絶対に保護すること"""
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_a2.db")
            init_db(db_path)
            y_d = (datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=9))).date() - datetime.timedelta(days=2)).isoformat()
            with get_conn(db_path) as conn:
                # lead0 は旧 bootstrap(12℃), lead1 は実運用 live(15℃)
                conn.execute(
                    "INSERT INTO forecast_snapshots (city_id, target_date, lead_days, source_id, issued_at, tmax, tmin, precip_mm, is_bootstrap) VALUES ('amagasaki', ?, 0, 'jma_seamless', '2026-12-29T00:00:00+09:00', 12.0, 5.0, 0.0, 1)",
                    (y_d,),
                )
                conn.execute(
                    "INSERT INTO forecast_snapshots (city_id, target_date, lead_days, source_id, issued_at, tmax, tmin, precip_mm, is_bootstrap) VALUES ('amagasaki', ?, 1, 'jma_seamless', '2026-12-28T18:30:00+09:00', 15.0, 5.0, 0.0, 0)",
                    (y_d,),
                )

            fake_prev = {
                "hourly": {
                    "time": [f"{y_d}T{h:02d}:00" for h in range(24)],
                    "temperature_2m_jma_seamless": [22.0] * 24,
                    "precipitation_jma_seamless": [0.0] * 24,
                    "temperature_2m_previous_day1_jma_seamless": [99.0] * 24,
                    "precipitation_previous_day1_jma_seamless": [0.0] * 24,
                }
            }
            with patch("collector._fetch_jma_daily_s1_month", return_value=[]), \
                 patch("collector._get_json", return_value=fake_prev), \
                 patch("collector.collect_amedas_for_date", return_value={"saved": 0, "scored": 0}):
                bootstrap_history(days=3, city_ids=["amagasaki"], db_path=db_path)

            with get_conn(db_path) as conn:
                ld0 = conn.execute("SELECT tmax, is_bootstrap FROM forecast_snapshots WHERE city_id='amagasaki' AND target_date=? AND lead_days=0 AND source_id='jma_seamless'", (y_d,)).fetchone()
                ld1 = conn.execute("SELECT tmax, is_bootstrap FROM forecast_snapshots WHERE city_id='amagasaki' AND target_date=? AND lead_days=1 AND source_id='jma_seamless'", (y_d,)).fetchone()
            self.assertEqual(ld0["tmax"], 22.0, "Old bootstrap row must be updated")
            self.assertEqual(ld1["tmax"], 15.0, "Live row (is_bootstrap=0) must NEVER be overwritten")

    def test_new_b1_init_db_closes_connection_cleanly(self):
        """重要度B1: init_db が SQLite 接続を明示的に閉じ ResourceWarning を出さないこと"""
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_b1.db")
            with warnings.catch_warnings(record=True) as w:
                warnings.simplefilter("always", ResourceWarning)
                init_db(db_path)
            unclosed = [x for x in w if issubclass(x.category, ResourceWarning)]
            self.assertEqual(len(unclosed), 0, f"Unclosed DB warnings: {unclosed}")

    def test_ux_hourly_single_weather_and_daily_compound_weather(self):
        """UX改善: 1時間天気は単体のみ、日別・週間は時間別推移から複合天気を生成すること"""
        self.assertEqual(_wmo_to_ja_hourly(1), "晴れ")
        self.assertEqual(_wmo_to_ja_hourly(2), "くもり")
        # 午前雨 → 午後晴れ = 「雨のち晴れ」
        hours = [(h, "雨", 1.5) for h in range(6, 12)] + [(h, "晴れ", 0.0) for h in range(12, 20)]
        self.assertEqual(_summarize_day_weather_from_hourly(hours), "雨のち晴れ")
        # 1日中くもりで1時間だけ雨 = 「くもり一時雨」
        hours2 = [(h, "雨" if h == 15 else "くもり", 1.0 if h == 15 else 0.0) for h in range(6, 21)]
        self.assertEqual(_summarize_day_weather_from_hourly(hours2), "くもり一時雨")

    # --- 再監査回帰テスト（S1〜S4, A1〜A3） ---

    def test_re_s1_bootstrap_30day_chunks_and_retry(self):
        """再監査S1: 30日分割とタイムアウト自動再試行＋欠損率レポートが機能すること"""
        calls = {"n": 0}

        def flaky_get(url, timeout=35):
            calls["n"] += 1
            if calls["n"] == 1:
                raise TimeoutError("simulated read timeout")
            return {"hourly": {"time": []}}

        with patch("collector._get_json", side_effect=flaky_get), patch("collector.time.sleep"):
            res = _get_json_with_retry("https://example.invalid/test", retries=3, backoff=0.01)
        self.assertEqual(res, {"hourly": {"time": []}})
        self.assertEqual(calls["n"], 2)

        chunk_urls = []
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_re_s1.db")
            init_db(db_path)

            def cap_get(url, timeout=35, retries=3, backoff=2.0):
                chunk_urls.append(url)
                return {"hourly": {"time": []}}

            with patch("collector._get_json_with_retry", side_effect=cap_get), \
                 patch("collector.time.sleep"):
                out = bootstrap_history(days=90, city_ids=["sendai"], chunk_days=30, skip_s1=True, db_path=db_path)
        self.assertEqual(len(chunk_urls), 3, f"90 days / 30-day chunks must issue 3 calls, got {len(chunk_urls)}")
        self.assertIn("sendai", out["missing_report"])

    def test_re_s2_hourly_6h_daily_precip_all_calibrated(self):
        """再監査S2: 1時間・6時間・日別降水確率が全時間軸で矛盾しないこと（尼崎1/1ケース）"""
        raw_h = [70.0, 60.0, 30.0, 10.0, 10.0, 0.0]
        raw_day_max = max(raw_h)
        cal_h = [_calibrate_hourly_pop_to_daily(v, raw_day_max, daily_pop=20) for v in raw_h]
        cal_6h = _calibrate_6h_blocks_to_daily([raw_h, [0.0], [10.0], [10.0]], daily_pop=20, is_today=False, cur_block=0)
        self.assertEqual(cal_h[0], 20)
        self.assertTrue(all(v <= 20 for v in cal_h), f"Hourly exceeded daily 20%: {cal_h}")
        self.assertEqual(cal_6h[0], max(cal_h))
        self.assertTrue(all(v <= 20 for v in cal_6h if v is not None))

    def test_re_s3_morning_rain_not_redistributed_to_future_blocks(self):
        """再監査S3: 朝に雨が降った後、午後の0%時間帯へ100%を再配分しないこと"""
        cal = _calibrate_6h_blocks_to_daily([[100.0], [0.0], [0.0], [0.0]], daily_pop=100, is_today=True, cur_block=1)
        self.assertEqual(cal, [None, 0, 0, 0])

    def test_re_a2_missing_hourly_blocks_returns_all_none(self):
        """再監査A2: 時間別データが完全欠損のとき一律80%を捏造せず全Noneを返すこと"""
        cal = _calibrate_6h_blocks_to_daily([[], [], [], []], daily_pop=80, is_today=False, cur_block=0)
        self.assertEqual(cal, [None, None, None, None])

    def test_re_s4_quarantine_invalid_2135_live_records_and_training_filter(self):
        """再監査S4: 12/30 21:35 の当日予報(lead=0)が学習から除外され、sanitize で隔離されること"""
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_re_s4.db")
            init_db(db_path)
            with get_conn(db_path) as conn:
                conn.execute(
                    "INSERT INTO amedas_observations (city_id, obs_date, station_id, obs_tmax, obs_tmin, obs_precip_sum, obs_rain_1mm, source_kind, fetched_at) VALUES ('amagasaki', '2026-12-30', '62051', 12.0, 5.0, 0.0, 0, 'amedas_point', '2026-12-31T00:30:00+09:00')"
                )
                # 不正な 21:35 当日予報(lead=0) + 正常な前日18:30(lead=1)
                conn.execute(
                    "INSERT INTO forecast_snapshots (city_id, target_date, lead_days, source_id, issued_at, tmax, tmin, precip_mm, is_bootstrap) VALUES ('amagasaki', '2026-12-30', 0, 'jma_seamless', '2026-12-30T21:35:00+09:00', 12.0, 5.0, 0.0, 0)"
                )
                conn.execute(
                    "INSERT INTO forecast_snapshots (city_id, target_date, lead_days, source_id, issued_at, tmax, tmin, precip_mm, is_bootstrap) VALUES ('amagasaki', '2026-12-30', 1, 'jma_seamless', '2026-12-29T18:30:00+09:00', 12.5, 5.0, 0.0, 0)"
                )
                conn.execute(
                    "INSERT INTO ai_predictions (city_id, target_date, lead_days, model_version_ids_json, pred_tmax, pred_tmin, pred_rain_prob, confidence, weights_json, stage, generated_at) VALUES ('amagasaki', '2026-12-30', 0, '{\"tmax\":1}', 12.0, 5.0, 10.0, 'high', '{}', 'v1', '2026-12-30T21:35:00+09:00')"
                )
                conn.execute(
                    "INSERT INTO daily_scores (city_id, target_date, lead_days, source_id, abs_err_tmax) VALUES ('amagasaki', '2026-12-30', 0, 'ai_blend', 0.0)"
                )
                conn.execute(
                    "INSERT INTO daily_scores (city_id, target_date, lead_days, source_id, abs_err_tmax) VALUES ('amagasaki', '2026-12-30', 0, 'jma_seamless', 0.0)"
                )
                conn.execute(
                    "INSERT INTO daily_scores (city_id, target_date, lead_days, source_id, abs_err_tmax) VALUES ('amagasaki', '2026-12-30', 1, 'jma_seamless', 0.5)"
                )
                # 隔離前でも _load_dataset(lead=0) は 21:35 レコードを除外する
                ds0 = _load_dataset(conn, "amagasaki", 0)
                ds1 = _load_dataset(conn, "amagasaki", 1)
            self.assertEqual(len(ds0), 0, "Invalid 21:35 lead=0 live snapshot must be filtered from training")
            self.assertEqual(len(ds1), 1, "Valid 18:30 lead=1 live snapshot must remain in training")

            res = sanitize_invalid_live_records(db_path=db_path)
            self.assertEqual(res["quarantined_scores"], 2)
            self.assertEqual(res["quarantined_snapshots"], 1)
            self.assertEqual(res["quarantined_predictions"], 1)
            self.assertEqual(res["after"]["daily_scores"], 1)
            self.assertEqual(res["after"]["live_snapshots"], 1)

    def test_re_a1_live_sample_days_matches_live_ranking_lead(self):
        """再監査A1: 当日6日＋翌日1日のとき liveSampleDays が 7 にならず 1（翌日と同条件）になること"""
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_re_a1.db")
            init_db(db_path)
            today = datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=9))).date()
            with get_conn(db_path) as conn:
                for i in range(1, 7):
                    d = (today - datetime.timedelta(days=i)).isoformat()
                    conn.execute(
                        "INSERT INTO daily_scores (city_id, target_date, lead_days, source_id, abs_err_tmax) VALUES ('amagasaki', ?, 0, 'ai_blend', 0.5)",
                        (d,),
                    )
                d1 = (today - datetime.timedelta(days=1)).isoformat()
                conn.execute(
                    "INSERT INTO daily_scores (city_id, target_date, lead_days, source_id, abs_err_tmax) VALUES ('amagasaki', ?, 1, 'ai_blend', 0.8)",
                    (d1,),
                )
            empty_om = {"daily": {"time": [today.isoformat()]}, "hourly": {"time": []}}
            with patch("forecaster._fetch_open_meteo_ensemble", return_value=empty_om), \
                 patch("forecaster._fetch_domestic_smap", return_value={}):
                res = build_ai_full(34.7336, 135.4064, db_path=db_path)
            sb = res["scoreboard"]
            self.assertEqual(sb["leadDays"], 1)
            self.assertEqual(sb["liveSampleDays"], 1)
            self.assertEqual(sb["rankingMode"], "backtest")

    def test_re_a3_other_7_sources_immutable_on_retry(self):
        """再監査A3: AI以外の国内3社・世界4モデルも正式保存済みなら再試行で上書きされず欠損分のみ補完"""
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_re_a3.db")
            init_db(db_path)
            target = datetime.date(2026, 12, 31)
            t_str = target.isoformat()
            with get_conn(db_path) as conn:
                conn.execute(
                    "INSERT INTO forecast_snapshots (city_id, target_date, lead_days, source_id, issued_at, tmax, tmin, precip_prob, is_bootstrap) VALUES ('amagasaki', ?, 0, 'weathernews', '2026-12-31T06:30:00+09:00', 10.0, 4.0, 20.0, 0)",
                    (t_str,),
                )
                conn.execute(
                    "INSERT INTO forecast_snapshots (city_id, target_date, lead_days, source_id, issued_at, tmax, tmin, precip_mm, is_bootstrap) VALUES ('amagasaki', ?, 0, 'jma_seamless', '2026-12-31T06:30:00+09:00', 11.0, 5.0, 0.0, 0)",
                    (t_str,),
                )

            def fake_get(url, timeout=25):
                if "/api/weather" in url:
                    return {
                        "sources": {
                            "weathernews": {"ok": True, "days": [{"date": t_str, "high": 99.0, "low": 99.0, "precip": [90]}]},
                            "yahoo": {"ok": True, "days": [{"date": t_str, "high": 12.0, "low": 5.0, "precip": [10]}]},
                            "tenki": {"ok": True, "days": [{"date": t_str, "high": 13.0, "low": 6.0, "precip": [20]}]},
                        }
                    }
                return {
                    "daily": {
                        "time": [t_str],
                        "temperature_2m_max_jma_seamless": [99.0],
                        "temperature_2m_min_jma_seamless": [99.0],
                        "precipitation_sum_jma_seamless": [50.0],
                        "temperature_2m_max_ecmwf_ifs025": [11.5],
                        "temperature_2m_min_ecmwf_ifs025": [4.5],
                        "precipitation_sum_ecmwf_ifs025": [0.0],
                    }
                }

            with patch("collector.CITIES", [CITIES[0]]), \
                 patch("collector._get_json", side_effect=fake_get), \
                 patch("collector.time.sleep"):
                res = collect_snapshots(lead_days=0, target_date=target, db_path=db_path)

            self.assertEqual(res["preserved_domestic"], 1)
            self.assertEqual(res["saved_domestic"], 2)
            self.assertEqual(res["preserved_global"], 1)
            with get_conn(db_path) as conn:
                wn = conn.execute("SELECT tmax FROM forecast_snapshots WHERE city_id='amagasaki' AND target_date=? AND source_id='weathernews'", (t_str,)).fetchone()[0]
                jma = conn.execute("SELECT tmax FROM forecast_snapshots WHERE city_id='amagasaki' AND target_date=? AND source_id='jma_seamless'", (t_str,)).fetchone()[0]
                yh = conn.execute("SELECT tmax FROM forecast_snapshots WHERE city_id='amagasaki' AND target_date=? AND source_id='yahoo'", (t_str,)).fetchone()[0]
            self.assertEqual(wn, 10.0, "Sealed weathernews forecast must NOT be overwritten")
            self.assertEqual(jma, 11.0, "Sealed jma_seamless forecast must NOT be overwritten")
            self.assertEqual(yh, 12.0, "Missing yahoo forecast should be filled on retry")

    # --- 第3回再監査回帰テスト（S1〜S3, A1〜A4） ---

    def test_r3_s1_midnight_rollover_cache_and_pick_day_entry(self):
        """第3回S1: 年越し(12/31->1/1)で1/1の予報を1/2に流用せず、日付変更でキャッシュ無効化されること"""
        days_dec31 = [
            {"label": "今日", "date": "12/31", "high": 5, "low": 1},
            {"label": "明日", "date": "1/1", "high": 10, "low": 2},
        ]
        # 1/1 は一致するが、1/2 は存在しないので None を返す（「明日」ラベルで 1/1 を流用しない！）
        self.assertEqual(_pick_day_entry(days_dec31, datetime.date(2027, 1, 1), 0)["high"], 10)
        self.assertIsNone(_pick_day_entry(days_dec31, datetime.date(2027, 1, 2), 1))

        # _dom_cache は (city_id, today) で分離されるため 12/31 のキャッシュが 1/1 でヒットしない
        _dom_cache.clear()
        _dom_cache[("amagasaki", "2026-12-31")] = (
            1e18,
            {"sources": {"weathernews": {"ok": True, "days": days_dec31}}},
        )
        # 1/1 呼び出し時はキャッシュミスして新規取得を試みる（モックで1/1と1/2を返す）
        days_jan1 = [
            {"label": "今日", "date": "1/1", "high": 10, "low": 2},
            {"label": "明日", "date": "1/2", "high": 8, "low": 1},
        ]

        class _Resp:
            def __enter__(self):
                return self
            def __exit__(self, *a):
                return False
            def read(self):
                return json.dumps({"sources": {"weathernews": {"ok": True, "days": days_jan1}}}).encode("utf-8")

        with patch("forecaster.urllib.request.urlopen", return_value=_Resp()):
            smap = _fetch_domestic_smap("amagasaki", datetime.date(2027, 1, 1))
        self.assertEqual(smap["2027-01-01"]["weathernews"]["tmax"], 10.0)
        self.assertEqual(smap["2027-01-02"]["weathernews"]["tmax"], 8.0)

    def test_r3_s2_empty_domestic_not_sealed_and_no_all_null_scores(self):
        """第3回S2: ok=Trueでも全指標nullの空予報は保存せず、再試行で修復可能。全指標null採点行も作らない"""
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_r3_s2.db")
            init_db(db_path)
            target = datetime.date(2026, 12, 31)
            t_str = target.isoformat()

            empty_dom = {
                "sources": {
                    s: {"ok": True, "days": [{"date": "12/31", "high": None, "low": None, "precip": []}]}
                    for s in ("weathernews", "yahoo", "tenki")
                }
            }
            valid_dom = {
                "sources": {
                    s: {"ok": True, "days": [{"date": "12/31", "high": 11.0, "low": 4.0, "precip": [20]}]}
                    for s in ("weathernews", "yahoo", "tenki")
                }
            }
            empty_om = {"daily": {"time": [t_str]}}

            with patch("collector.CITIES", [CITIES[0]]), \
                 patch("collector._get_json", side_effect=lambda url, timeout=25: empty_dom if "/api/weather" in url else empty_om), \
                 patch("collector.time.sleep"):
                r1 = collect_snapshots(lead_days=0, target_date=target, db_path=db_path)
            self.assertEqual(r1["saved_domestic"], 0, "Empty domestic rows must NOT be saved")

            # 正常データで再試行すると 3社すべて保存できる
            with patch("collector.CITIES", [CITIES[0]]), \
                 patch("collector._get_json", side_effect=lambda url, timeout=25: valid_dom if "/api/weather" in url else empty_om), \
                 patch("collector.time.sleep"):
                r2 = collect_snapshots(lead_days=0, target_date=target, db_path=db_path)
            self.assertEqual(r2["saved_domestic"], 3)

            # 全指標 null のスナップショットが直接入っても score_date は採点行を作らない
            with get_conn(db_path) as conn:
                conn.execute(
                    "INSERT INTO amedas_observations (city_id, obs_date, station_id, obs_tmax, obs_tmin, obs_precip_sum, obs_rain_1mm, source_kind, fetched_at) VALUES ('amagasaki', '2026-12-29', '62051', 12.0, 5.0, 0.0, 0, 'amedas_point', '2026-12-30T00:30:00+09:00')"
                )
                conn.execute(
                    "INSERT INTO forecast_snapshots (city_id, target_date, lead_days, source_id, issued_at, tmax, tmin, precip_prob, precip_mm, is_bootstrap) VALUES ('amagasaki', '2026-12-29', 0, 'weathernews', '2026-12-29T06:30:00+09:00', NULL, NULL, NULL, NULL, 0)"
                )
            sc = score_date(datetime.date(2026, 12, 29), db_path=db_path)
            self.assertEqual(sc["scored"], 0)

    def test_r3_s3_future_hour_not_used_as_current_and_fixed_48h(self):
        """第3回S3: 10時・11時欠損で12時=25℃のとき、現在10時の気温に25℃を流用せず48時間枠を固定する"""
        jst = datetime.timezone(datetime.timedelta(hours=9))
        fake_now = datetime.datetime(2026, 12, 31, 10, 15, tzinfo=jst)
        om_missing_10_11 = {
            "daily": {
                "time": ["2026-12-31"],
                "temperature_2m_max_jma_seamless": [12.0],
                "temperature_2m_min_jma_seamless": [5.0],
                "precipitation_sum_jma_seamless": [0.0],
                "precipitation_probability_max_jma_seamless": [0.0],
                "weather_code_jma_seamless": [1],
            },
            "hourly": {
                "time": ["2026-12-31T10:00", "2026-12-31T11:00", "2026-12-31T12:00"],
                "temperature_2m_jma_seamless": [None, None, 25.0],
                "precipitation_jma_seamless": [None, None, 0.0],
                "precipitation_probability_jma_seamless": [None, None, 0.0],
                "weather_code_jma_seamless": [None, None, 1],
            },
        }
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_r3_s3.db")
            init_db(db_path)

            class _FakeDT(datetime.datetime):
                @classmethod
                def now(cls, tz=None):
                    return fake_now

            with patch("forecaster.datetime.datetime", _FakeDT), \
                 patch("forecaster._fetch_open_meteo_ensemble", return_value=om_missing_10_11), \
                 patch("forecaster._fetch_domestic_smap", return_value={}):
                res = build_ai_full(34.7336, 135.4064, db_path=db_path)

        self.assertIsNone(res["overview"]["current"], "Future 12:00 temp must NOT be used for 10:00 current")
        pts = res["hourly"]["points"]
        self.assertEqual(len(pts), 48)
        self.assertEqual(pts[0]["time"], "2026-12-31T10:00")
        self.assertIsNone(pts[0]["temp"])
        self.assertEqual(pts[1]["time"], "2026-12-31T11:00")
        self.assertIsNone(pts[1]["temp"])
        self.assertEqual(pts[2]["time"], "2026-12-31T12:00")
        self.assertEqual(pts[2]["temp"], 25.0)

    def test_r3_a1_daily_80_all_zero_hourly_returns_unknown_blocks(self):
        """第3回A1: 日別80%なのに全時間帯0%のときは時間帯不明(None)を返し、朝の雨の未来再配分禁止も維持"""
        self.assertEqual(
            _calibrate_6h_blocks_to_daily([[0.0], [0.0], [0.0], [0.0]], daily_pop=80, is_today=False, cur_block=0),
            [None, None, None, None],
        )
        # 朝の雨(S3)は引き続き [None, 0, 0, 0]
        self.assertEqual(
            _calibrate_6h_blocks_to_daily([[100.0], [0.0], [0.0], [0.0]], daily_pop=100, is_today=True, cur_block=1),
            [None, 0, 0, 0],
        )

    def test_r3_a2_generate_predictions_after_0900_revision_only(self):
        """第3回A2: 当日09:00 JST以降の generate_predictions(lead=0) は正式保存せず履歴のみ記録"""
        jst = datetime.timezone(datetime.timedelta(hours=9))
        fake_now = datetime.datetime(2026, 12, 31, 10, 0, tzinfo=jst)
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_r3_a2.db")
            init_db(db_path)
            with get_conn(db_path) as conn:
                for gm in GLOBAL_MODELS:
                    conn.execute(
                        "INSERT INTO forecast_snapshots (city_id, target_date, lead_days, source_id, issued_at, tmax, tmin, precip_mm, is_bootstrap) VALUES ('amagasaki', '2026-12-31', 0, ?, '2026-12-31T06:30:00+09:00', 10.0, 4.0, 0.0, 0)",
                        (gm,),
                    )

            class _FakeDT(datetime.datetime):
                @classmethod
                def now(cls, tz=None):
                    return fake_now

            with patch("trainer.datetime.datetime", _FakeDT), \
                 patch("trainer.predict_day_from_smap", return_value={
                     "tmax": 10.2, "tmin": 4.1, "rain_prob": 15.0,
                     "tmax_err": 0.9, "tmin_err": 1.0, "confidence": "high",
                     "weights": {"jma_seamless": 0.25}, "version_ids": {"tmax": 1}, "stage": "v1",
                 }):
                res = generate_predictions(lead_days=0, target_date=datetime.date(2026, 12, 31), db_path=db_path)
            self.assertEqual(res["generated"], 0)
            self.assertTrue(res["late_after_deadline"])
            self.assertEqual(res["revision_only"], 1)
            with get_conn(db_path) as conn:
                self.assertEqual(conn.execute("SELECT COUNT(*) FROM ai_predictions").fetchone()[0], 0)
                self.assertEqual(conn.execute("SELECT COUNT(*) FROM ai_prediction_revisions").fetchone()[0], 1)

    def test_r3_a3_bootstrap_rejects_1h_only_and_reports_metric_valid_pct(self):
        """第3回A3: 1時間分しか無い日の日別確定を拒否し、missing_report に項目別有効率を含むこと"""
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_r3_a3.db")
            init_db(db_path)
            y_d = (datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=9))).date() - datetime.timedelta(days=2)).isoformat()
            one_hour_only = {
                "hourly": {
                    "time": [f"{y_d}T12:00"],
                    "temperature_2m_jma_seamless": [15.0],
                    "precipitation_jma_seamless": [0.0],
                }
            }
            with patch("collector._get_json_with_retry", return_value=one_hour_only), patch("collector.time.sleep"):
                out = bootstrap_history(days=3, city_ids=["amagasaki"], chunk_days=30, skip_s1=True, db_path=db_path)
            rep = out["missing_report"]["amagasaki"]["jma_seamless_lead0"]
            self.assertEqual(rep["rows"], 0, "1-hour-only day must NOT be saved as daily snapshot")
            self.assertIn("tmaxValidPct", rep)
            self.assertIn("tminValidPct", rep)
            self.assertIn("precipValidPct", rep)

    def test_r3_a4_job_summary_valid_json_over_1000_chars(self):
        """第3回A4: 1000文字超の運用ログでも途中切断せず常に妥当なJSONとして保存されること"""
        med = {"cities": {f"c{i}": "x" * 100 for i in range(25)}}
        s_med = _serialize_job_summary(med)
        self.assertGreater(len(s_med), 1000)
        parsed_med = json.loads(s_med)
        self.assertEqual(len(parsed_med["cities"]), 25)

        huge = {"blob": "a" * 50000}
        s_huge = _serialize_job_summary(huge)
        parsed_huge = json.loads(s_huge)
        self.assertTrue(parsed_huge["truncated"])

    # --- 第4回再監査回帰テスト（単体＋build_ai_full結合テスト: S1, S2, A1, A2, B1） ---

    def test_r4_s1_overnight_heavy_rain_not_dropped_unit_and_integration(self):
        """第4回S1: 0〜5時毎時10mm大雨＋6〜23時晴れ(日合計60mm)で『晴れ』にならず『雨のち晴れ』になること"""
        hours = [(h, "大雨", 10.0) for h in range(0, 6)] + [(h, "晴れ", 0.0) for h in range(6, 24)]
        wx = _summarize_day_weather_from_hourly(hours)
        self.assertEqual(wx, "雨のち晴れ")

        # build_ai_full 結合テスト
        jst = datetime.timezone(datetime.timedelta(hours=9))
        fake_now = datetime.datetime(2026, 12, 31, 9, 0, tzinfo=jst)
        om = {
            "daily": {
                "time": ["2026-12-31"],
                "temperature_2m_max_jma_seamless": [14.0],
                "temperature_2m_min_jma_seamless": [6.0],
                "precipitation_sum_jma_seamless": [60.0],
                "precipitation_probability_max_jma_seamless": [100.0],
                "weather_code_jma_seamless": [1],
            },
            "hourly": {
                "time": [f"2026-12-31T{h:02d}:00" for h in range(24)],
                "temperature_2m_jma_seamless": [10.0] * 24,
                "precipitation_jma_seamless": [10.0] * 6 + [0.0] * 18,
                "precipitation_probability_jma_seamless": [100.0] * 6 + [0.0] * 18,
                "weather_code_jma_seamless": [65] * 6 + [1] * 18,
            },
        }
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_r4_s1.db")
            init_db(db_path)

            class _FakeDT(datetime.datetime):
                @classmethod
                def now(cls, tz=None):
                    return fake_now

            with patch("forecaster.datetime.datetime", _FakeDT), \
                 patch("forecaster._fetch_open_meteo_ensemble", return_value=om), \
                 patch("forecaster._fetch_domestic_smap", return_value={}):
                res = build_ai_full(34.7336, 135.4064, db_path=db_path)
        self.assertEqual(res["overview"]["days"][0]["weather"], "雨のち晴れ")
        self.assertEqual(res["weekly"][0]["weather"], "雨のち晴れ")

    def test_r4_s2_daily_3mm_not_heavy_rain_unit_and_integration(self):
        """第4回S2: 日合計3.1mm・時間別欠損・晴れ系コードで『大雨』にならず『雨』になること"""
        wx_3mm = _weighted_weather_daily_ja({"jma_seamless": 1}, {"jma_seamless": 1.0}, daily_rain_mm=3.1)
        self.assertEqual(wx_3mm, "雨")
        wx_35mm = _weighted_weather_daily_ja({"jma_seamless": 1}, {"jma_seamless": 1.0}, daily_rain_mm=35.0)
        self.assertEqual(wx_35mm, "大雨")

        # build_ai_full 結合テスト（時間別欠損・日合計3.1mm）
        jst = datetime.timezone(datetime.timedelta(hours=9))
        fake_now = datetime.datetime(2026, 12, 31, 9, 0, tzinfo=jst)
        om = {
            "daily": {
                "time": ["2026-12-31"],
                "temperature_2m_max_jma_seamless": [12.0],
                "temperature_2m_min_jma_seamless": [5.0],
                "precipitation_sum_jma_seamless": [3.1],
                "precipitation_probability_max_jma_seamless": [60.0],
                "weather_code_jma_seamless": [1],
            },
            "hourly": {"time": []},
        }
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_r4_s2.db")
            init_db(db_path)

            class _FakeDT(datetime.datetime):
                @classmethod
                def now(cls, tz=None):
                    return fake_now

            with patch("forecaster.datetime.datetime", _FakeDT), \
                 patch("forecaster._fetch_open_meteo_ensemble", return_value=om), \
                 patch("forecaster._fetch_domestic_smap", return_value={}):
                res = build_ai_full(34.7336, 135.4064, db_path=db_path)
        self.assertEqual(res["overview"]["days"][0]["weather"], "雨")
        self.assertNotEqual(res["overview"]["days"][0]["weather"], "大雨")

    def test_r4_a1_hourly_pop_none_when_daily_80_and_all_zero_integration(self):
        """第4回A1: 日別80%かつ全24時間の元予報が0%のとき、6時間だけでなく1時間予報もNoneになること"""
        self.assertIsNone(_calibrate_hourly_pop_to_daily(0.0, 0.0, 80))
        self.assertEqual(_calibrate_hourly_pop_to_daily(0.0, 0.0, 10), 0)

        jst = datetime.timezone(datetime.timedelta(hours=9))
        fake_now = datetime.datetime(2026, 12, 31, 9, 0, tzinfo=jst)
        om = {
            "daily": {
                "time": ["2026-12-31"],
                "temperature_2m_max_jma_seamless": [12.0],
                "temperature_2m_min_jma_seamless": [5.0],
                "precipitation_sum_jma_seamless": [0.0],
                "precipitation_probability_max_jma_seamless": [80.0],
                "weather_code_jma_seamless": [3],
            },
            "hourly": {
                "time": [f"2026-12-31T{h:02d}:00" for h in range(24)],
                "temperature_2m_jma_seamless": [10.0] * 24,
                "precipitation_jma_seamless": [0.0] * 24,
                "precipitation_probability_jma_seamless": [0.0] * 24,
                "weather_code_jma_seamless": [3] * 24,
            },
        }
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_r4_a1.db")
            init_db(db_path)

            class _FakeDT(datetime.datetime):
                @classmethod
                def now(cls, tz=None):
                    return fake_now

            with patch("forecaster.datetime.datetime", _FakeDT), \
                 patch("forecaster._fetch_open_meteo_ensemble", return_value=om), \
                 patch("forecaster._fetch_domestic_smap", return_value={}):
                res = build_ai_full(34.7336, 135.4064, db_path=db_path)
        self.assertEqual(res["overview"]["days"][0]["rainProb"], 80)
        self.assertEqual(res["overview"]["days"][0]["precip"], [None, None, None, None])
        today_pts = [p for p in res["hourly"]["points"] if p["time"].startswith("2026-12-31")]
        self.assertTrue(all(p["pop"] is None for p in today_pts), f"Expected all None hourly pops, got {[p['pop'] for p in today_pts]}")

    def test_r4_a2_null_score_rows_excluded_in_ai_full_and_app_scoreboard(self):
        """第4回A2: 正常採点1日＋全指標null採点6日で liveSampleDays=1・rankingMode=backtest に統一されること"""
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_r4_a2.db")
            init_db(db_path)
            today = datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=9))).date()
            with get_conn(db_path) as conn:
                d0 = (today - datetime.timedelta(days=1)).isoformat()
                conn.execute(
                    "INSERT INTO daily_scores (city_id, target_date, lead_days, source_id, abs_err_tmax, abs_err_tmin, rain_hit) VALUES ('amagasaki', ?, 1, 'ai_blend', 0.5, 0.4, 1)",
                    (d0,),
                )
                for i in range(2, 8):
                    di = (today - datetime.timedelta(days=i)).isoformat()
                    conn.execute(
                        "INSERT INTO daily_scores (city_id, target_date, lead_days, source_id, abs_err_tmax, abs_err_tmin, rain_hit) VALUES ('amagasaki', ?, 1, 'ai_blend', NULL, NULL, NULL)",
                        (di,),
                    )
                rk_app = _query_score_table(conn, "daily_scores", "amagasaki", 1, (today - datetime.timedelta(days=30)).isoformat())

            empty_om = {"daily": {"time": [today.isoformat()]}, "hourly": {"time": []}}
            with patch("forecaster._fetch_open_meteo_ensemble", return_value=empty_om), \
                 patch("forecaster._fetch_domestic_smap", return_value={}):
                res = build_ai_full(34.7336, 135.4064, db_path=db_path)

            sb = res["scoreboard"]
            self.assertEqual(sb["liveSampleDays"], 1)
            self.assertEqual(sb["rankingMode"], "backtest")
            self.assertEqual(rk_app[0]["sampleDays"], 1)
            self.assertEqual(rk_app[0]["tmaxDays"], 1)
            self.assertEqual(rk_app[0]["rainDays"], 1)

    def test_r4_b1_all_hourly_missing_still_returns_48_null_slots(self):
        """第4回B1: 時間別データが完全にゼロでも現在時刻基準の48件null枠を返すこと"""
        jst = datetime.timezone(datetime.timedelta(hours=9))
        fake_now = datetime.datetime(2026, 12, 31, 10, 0, tzinfo=jst)
        om = {"daily": {"time": ["2026-12-31"]}, "hourly": {"time": []}}
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_r4_b1.db")
            init_db(db_path)

            class _FakeDT(datetime.datetime):
                @classmethod
                def now(cls, tz=None):
                    return fake_now

            with patch("forecaster.datetime.datetime", _FakeDT), \
                 patch("forecaster._fetch_open_meteo_ensemble", return_value=om), \
                 patch("forecaster._fetch_domestic_smap", return_value={}):
                res = build_ai_full(34.7336, 135.4064, db_path=db_path)
        pts = res["hourly"]["points"]
        self.assertEqual(len(pts), 48)
        self.assertEqual(pts[0]["time"], "2026-12-31T10:00")
        self.assertTrue(all(p["temp"] is None and p["weather"] is None for p in pts))

    # --- 第5回再監査回帰テスト（S1〜S3, A1 + 天気組み合わせ網羅テスト） ---

    def test_r5_s1_s2_early_rain_and_thunder_preserved_with_am_pm_change(self):
        """第5回S1/S2: 午前午後が変わっても早朝60mm大雨・深夜雷雨・昼間1時間雷雨が絶対に消えないこと"""
        # S1: 0-5時大雨60mm + 6-11時晴れ + 12-23時くもり → 雨を含み「晴れのちくもり」にならない
        h_s1 = (
            [(h, "大雨", 10.0) for h in range(0, 6)]
            + [(h, "晴れ", 0.0) for h in range(6, 12)]
            + [(h, "くもり", 0.0) for h in range(12, 24)]
        )
        wx_s1 = _summarize_day_weather_from_hourly(h_s1)
        self.assertIn("雨", wx_s1, f"Early 60mm rain vanished: {wx_s1}")

        # S2-a: 0-11時晴れ + 12-21時くもり + 22-23時雷雨16mm → 雷を含む
        h_s2a = (
            [(h, "晴れ", 0.0) for h in range(0, 12)]
            + [(h, "くもり", 0.0) for h in range(12, 22)]
            + [(h, "雷雨", 8.0) for h in range(22, 24)]
        )
        wx_s2a = _summarize_day_weather_from_hourly(h_s2a)
        self.assertIn("雷", wx_s2a, f"Late night thunder vanished: {wx_s2a}")

        # S2-b: 昼間1時間だけ雷雨 → 雷を含む（「晴れ一時雨」にならない）
        h_s2b = [(h, "雷雨" if h == 15 else "晴れ", 5.0 if h == 15 else 0.0) for h in range(0, 24)]
        wx_s2b = _summarize_day_weather_from_hourly(h_s2b)
        self.assertIn("雷", wx_s2b, f"Daytime 1h thunder vanished: {wx_s2b}")

    def test_r5_s3_single_sunny_hour_does_not_override_daily_heavy_rain(self):
        """第5回S3: 日別大雨60mm・降水確率90%で時間別が1時間だけ晴れ(残り23時間欠損)のとき『晴れ』で上書きしない"""
        jst = datetime.timezone(datetime.timedelta(hours=9))
        fake_now = datetime.datetime(2026, 12, 31, 9, 0, tzinfo=jst)
        om = {
            "daily": {
                "time": ["2026-12-31"],
                "temperature_2m_max_jma_seamless": [14.0],
                "temperature_2m_min_jma_seamless": [8.0],
                "precipitation_sum_jma_seamless": [60.0],
                "precipitation_probability_max_jma_seamless": [90.0],
                "weather_code_jma_seamless": [65],
            },
            "hourly": {
                "time": ["2026-12-31T12:00"],
                "temperature_2m_jma_seamless": [14.0],
                "precipitation_jma_seamless": [0.0],
                "precipitation_probability_jma_seamless": [0.0],
                "weather_code_jma_seamless": [1],
            },
        }
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_r5_s3.db")
            init_db(db_path)

            class _FakeDT(datetime.datetime):
                @classmethod
                def now(cls, tz=None):
                    return fake_now

            with patch("forecaster.datetime.datetime", _FakeDT), \
                 patch("forecaster._fetch_open_meteo_ensemble", return_value=om), \
                 patch("forecaster._fetch_domestic_smap", return_value={}):
                res = build_ai_full(34.7336, 135.4064, db_path=db_path)
        self.assertEqual(res["overview"]["days"][0]["weather"], "大雨")
        self.assertEqual(res["weekly"][0]["weather"], "大雨")

    def test_r5_a1_no_extreme_1pct_to_80pct_blowup_integration(self):
        """第5回A1: 日別80%・0時1%・残り0%のとき、1%を80%に跳ね上げず1h・6hともに時間帯不明(None)にすること"""
        self.assertIsNone(_calibrate_hourly_pop_to_daily(1.0, 1.0, 80))
        self.assertEqual(
            _calibrate_6h_blocks_to_daily([[1.0, 0.0], [0.0], [0.0], [0.0]], daily_pop=80, is_today=False, cur_block=0),
            [None, None, None, None],
        )

        jst = datetime.timezone(datetime.timedelta(hours=9))
        fake_now = datetime.datetime(2026, 12, 31, 0, 0, tzinfo=jst)
        om = {
            "daily": {
                "time": ["2026-12-31"],
                "temperature_2m_max_jma_seamless": [12.0],
                "temperature_2m_min_jma_seamless": [5.0],
                "precipitation_sum_jma_seamless": [0.0],
                "precipitation_probability_max_jma_seamless": [80.0],
                "weather_code_jma_seamless": [3],
            },
            "hourly": {
                "time": [f"2026-12-31T{h:02d}:00" for h in range(24)],
                "temperature_2m_jma_seamless": [10.0] * 24,
                "precipitation_jma_seamless": [0.0] * 24,
                "precipitation_probability_jma_seamless": [1.0] + [0.0] * 23,
                "weather_code_jma_seamless": [3] * 24,
            },
        }
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_r5_a1.db")
            init_db(db_path)

            class _FakeDT(datetime.datetime):
                @classmethod
                def now(cls, tz=None):
                    return fake_now

            with patch("forecaster.datetime.datetime", _FakeDT), \
                 patch("forecaster._fetch_open_meteo_ensemble", return_value=om), \
                 patch("forecaster._fetch_domestic_smap", return_value={}):
                res = build_ai_full(34.7336, 135.4064, db_path=db_path)
        self.assertEqual(res["overview"]["days"][0]["precip"], [None, None, None, None])
        today_pts = [p for p in res["hourly"]["points"] if p["time"].startswith("2026-12-31")]
        self.assertTrue(all(p["pop"] is None for p in today_pts))

    def test_r5_exhaustive_weather_matrix_invariants(self):
        """第5回網羅テスト: 早朝・午前・午後・深夜 × (晴れ/くもり/雨/雪/雷雨) の全組み合わせで不変条件を検証"""
        states = [
            ("晴れ", 0.0),
            ("くもり", 0.0),
            ("雨", 3.0),
            ("雪", 1.0),
            ("雷雨", 8.0),
        ]
        checked = 0
        for e_wx, e_mm in states:
            for am_wx, am_mm in states:
                for pm_wx, pm_mm in states:
                    for l_wx, l_mm in states:
                        hours = (
                            [(h, e_wx, e_mm) for h in range(0, 6)]
                            + [(h, am_wx, am_mm) for h in range(6, 12)]
                            + [(h, pm_wx, pm_mm) for h in range(12, 22)]
                            + [(h, l_wx, l_mm) for h in range(22, 24)]
                        )
                        out = _summarize_day_weather_from_hourly(hours)
                        self.assertIsNotNone(out)
                        all_wxs = (e_wx, am_wx, pm_wx, l_wx)
                        if "雷雨" in all_wxs:
                            self.assertIn("雷", out, f"Thunder lost for {all_wxs} -> {out}")
                        if "雪" in all_wxs:
                            # 第6回S1: 雷雨と共存する194通りも含め、全625通りで雪の保持を例外なく検証！
                            self.assertIn("雪", out, f"Snow lost for {all_wxs} -> {out}")
                        if "雨" in all_wxs:
                            # 第7回S1: 雪＋普通雨110通りを含む全625通りで普通雨の独立保持を検証！
                            self.assertIn("雨", out.replace("雷雨", ""), f"Plain rain lost for {all_wxs} -> {out}")
                        if any(w in ("雨", "雪", "雷雨") for w in all_wxs):
                            self.assertTrue(
                                any(k in out for k in ("雨", "雪", "雷")),
                                f"Precip lost for {all_wxs} -> {out}",
                            )
                        checked += 1
        self.assertEqual(checked, 625)  # 5^4 = 625 combinations!

    # --- 第6回再監査回帰テスト（S1〜S3, A1: 24時刻大雨・時系列順序・12〜18h境界値・build_ai_full結合） ---

    def test_r6_s2_single_heavy_rain_hour_preserved_across_all_24_hours(self):
        """第6回S2: 午前晴れ・午後くもりで0〜23時のどの1時間に10mm大雨が起きても雨が絶対に消えないこと"""
        for rain_h in range(24):
            hours = []
            for h in range(24):
                if h == rain_h:
                    hours.append((h, "大雨", 10.0))
                elif h < 12:
                    hours.append((h, "晴れ", 0.0))
                else:
                    hours.append((h, "くもり", 0.0))
            wx = _summarize_day_weather_from_hourly(hours)
            self.assertIsNotNone(wx)
            self.assertIn("雨", wx, f"1h heavy rain at {rain_h}:00 vanished -> {wx}")

    def test_r6_s3_chronological_thunder_order_not_reversed(self):
        """第6回S3: 0-12時雨・12-22時晴れ・22-24時雷雨で『雷雨のち晴れ』に逆転せず、夜の雷雨が後ろに来ること"""
        hours = (
            [(h, "雨", 2.0) for h in range(0, 12)]
            + [(h, "晴れ", 0.0) for h in range(12, 22)]
            + [(h, "雷雨", 8.0) for h in range(22, 24)]
        )
        wx = _summarize_day_weather_from_hourly(hours)
        self.assertIsNotNone(wx)
        self.assertIn("雨", wx)
        self.assertIn("晴れ", wx)
        self.assertIn("雷", wx)
        self.assertFalse(wx.startswith("雷雨のち晴れ"), f"Thunder time order reversed: {wx}")
        self.assertLess(wx.index("晴れ"), wx.index("雷"), f"Night thunder must appear after daytime sun: {wx}")

        # 雪(0-6時) + 晴れ(6-22時) + 雷雨(22-24時) → 雪が先、雷雨が後
        hours_snow_thunder = (
            [(h, "雪", 1.0) for h in range(0, 6)]
            + [(h, "晴れ", 0.0) for h in range(6, 22)]
            + [(h, "雷雨", 8.0) for h in range(22, 24)]
        )
        wx_st = _summarize_day_weather_from_hourly(hours_snow_thunder)
        self.assertIn("雪", wx_st)
        self.assertIn("雷", wx_st)
        self.assertLess(wx_st.index("雪"), wx_st.index("雷"), f"Snow/thunder order wrong: {wx_st}")

    def test_r6_a1_partial_missing_12_to_18_hours_does_not_flip_daily_60mm_to_sunny(self):
        """第6回A1: 日別大雨60mm・降水確率90%で時間別が1〜18時間だけ晴れ(残り欠損)でも『大雨』を維持すること"""
        jst = datetime.timezone(datetime.timedelta(hours=9))
        fake_now = datetime.datetime(2026, 12, 31, 9, 0, tzinfo=jst)
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_r6_a1.db")
            init_db(db_path)

            class _FakeDT(datetime.datetime):
                @classmethod
                def now(cls, tz=None):
                    return fake_now

            for n_valid in (1, 11, 12, 13, 16, 18):
                # 6時から n_valid 時間分だけ晴れ（早朝・深夜が欠損）
                hrs = [6 + i for i in range(n_valid) if 6 + i < 24]
                om = {
                    "daily": {
                        "time": ["2026-12-31"],
                        "temperature_2m_max_jma_seamless": [14.0],
                        "temperature_2m_min_jma_seamless": [8.0],
                        "precipitation_sum_jma_seamless": [60.0],
                        "precipitation_probability_max_jma_seamless": [90.0],
                        "weather_code_jma_seamless": [65],
                    },
                    "hourly": {
                        "time": [f"2026-12-31T{h:02d}:00" for h in hrs],
                        "temperature_2m_jma_seamless": [14.0] * len(hrs),
                        "precipitation_jma_seamless": [0.0] * len(hrs),
                        "precipitation_probability_jma_seamless": [0.0] * len(hrs),
                        "weather_code_jma_seamless": [1] * len(hrs),
                    },
                }
                with patch("forecaster.datetime.datetime", _FakeDT), \
                     patch("forecaster._fetch_open_meteo_ensemble", return_value=om), \
                     patch("forecaster._fetch_domestic_smap", return_value={}):
                    res = build_ai_full(34.7336, 135.4064, db_path=db_path)
                self.assertEqual(
                    res["overview"]["days"][0]["weather"],
                    "大雨",
                    f"Flipped to {res['overview']['days'][0]['weather']} at n_valid={n_valid}",
                )

    # --- 第7回再監査回帰テスト（S1: 雪+普通雨, S2: 同種再発生, A1: 1〜23h全欠損境界＋欠測位置） ---

    def test_r7_s1_snow_and_plain_rain_both_preserved(self):
        """第7回S1: 雪＋普通雨の共存で普通雨が消えないこと"""
        # 例1: 0-12時雪、12-22時晴れ、22-24時大雨20mm
        h1 = (
            [(h, "雪", 1.0) for h in range(0, 12)]
            + [(h, "晴れ", 0.0) for h in range(12, 22)]
            + [(h, "大雨", 10.0) for h in range(22, 24)]
        )
        wx1 = _summarize_day_weather_from_hourly(h1)
        self.assertIn("雪", wx1)
        self.assertIn("雨", wx1.replace("雷雨", ""))
        self.assertLess(wx1.index("雪"), wx1.index("雨"))

        # 例2: 0-6時大雨60mm、6-24時雪
        h2 = [(h, "大雨", 10.0) for h in range(0, 6)] + [(h, "雪", 1.0) for h in range(6, 24)]
        wx2 = _summarize_day_weather_from_hourly(h2)
        self.assertIn("雨", wx2.replace("雷雨", ""))
        self.assertIn("雪", wx2)
        self.assertLess(wx2.index("雨"), wx2.index("雪"))

    def test_r7_s2_same_kind_recurrence_after_clear_break(self):
        """第7回S2: 朝→昼晴れ→夜遅く再び同種イベント（雨・雷雨・雪）で夜の再発生が消えないこと"""
        for kind, mm, token in (("雨", 2.0, "雨"), ("雷雨", 8.0, "雷雨"), ("雪", 1.0, "雪")):
            hours = (
                [(h, kind, mm) for h in range(0, 12)]
                + [(h, "晴れ", 0.0) for h in range(12, 22)]
                + [(h, kind, mm) for h in range(22, 24)]
            )
            wx = _summarize_day_weather_from_hourly(hours)
            self.assertIn("再び", wx, f"Recurrence missing for {kind}: {wx}")
            self.assertIn(token, wx.split("再び", 1)[1], f"Recurring token missing: {wx}")

        # 早朝に雪が断続して午後に本雪になる札幌型ケースで「早朝再び雪・早朝再び雪」と重複しないこと
        h_sapporo = (
            [(0, "雪", 0.5), (1, "雨", 0.5), (2, "雪", 0.5), (3, "雨", 0.5), (4, "雨", 0.5), (5, "雨", 0.5)]
            + [(h, "雨", 1.0) for h in range(6, 12)]
            + [(h, "雪", 1.0) for h in range(12, 24)]
        )
        wx_sap = _summarize_day_weather_from_hourly(h_sapporo)
        self.assertNotIn("早朝再び", wx_sap, f"Early snow must not say 再び before PM snow: {wx_sap}")
        self.assertIn("早朝も雪", wx_sap, f"Expected natural 早朝も雪: {wx_sap}")

        # 24時間すべて0.1mm(計2.4mm)・晴れコードでも日別60mm大雨なら日別モデルを優先
        h_24_tiny = [(h, "晴れ", 0.1) for h in range(24)]
        self.assertIsNone(_summarize_day_weather_from_hourly(h_24_tiny, daily_rain_mm=60.0, daily_pop=90))

    def test_r7_a1_all_1_to_23_missing_hours_and_positions_preserve_daily_60mm(self):
        """第7回A1: 1〜23時間すべての欠損数＋欠測位置（早朝/日中/深夜）で日別60mmが晴れに逆転しないこと"""
        jst = datetime.timezone(datetime.timedelta(hours=9))
        fake_now = datetime.datetime(2026, 12, 31, 9, 0, tzinfo=jst)
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test_r7_a1.db")
            init_db(db_path)

            class _FakeDT(datetime.datetime):
                @classmethod
                def now(cls, tz=None):
                    return fake_now

            # 1〜23時間すべての有効件数（末尾欠損・先頭欠損・中間欠損を含む）
            hour_sets = [list(range(0, n)) for n in range(1, 24)]
            hour_sets.append([h for h in range(24) if h != 14])  # 日中1時間だけ欠損(23h)
            hour_sets.append([h for h in range(24) if h not in (0, 1)])  # 早朝2時間欠損(22h)
            for hrs in hour_sets:
                om = {
                    "daily": {
                        "time": ["2026-12-31"],
                        "temperature_2m_max_jma_seamless": [14.0],
                        "temperature_2m_min_jma_seamless": [8.0],
                        "precipitation_sum_jma_seamless": [60.0],
                        "precipitation_probability_max_jma_seamless": [90.0],
                        "weather_code_jma_seamless": [65],
                    },
                    "hourly": {
                        "time": [f"2026-12-31T{h:02d}:00" for h in hrs],
                        "temperature_2m_jma_seamless": [14.0] * len(hrs),
                        "precipitation_jma_seamless": [0.0] * len(hrs),
                        "precipitation_probability_jma_seamless": [0.0] * len(hrs),
                        "weather_code_jma_seamless": [1] * len(hrs),
                    },
                }
                with patch("forecaster.datetime.datetime", _FakeDT), \
                     patch("forecaster._fetch_open_meteo_ensemble", return_value=om), \
                     patch("forecaster._fetch_domestic_smap", return_value={}):
                    res = build_ai_full(34.7336, 135.4064, db_path=db_path)
                self.assertEqual(
                    res["overview"]["days"][0]["weather"],
                    "大雨",
                    f"Flipped to {res['overview']['days'][0]['weather']} for len={len(hrs)}",
                )


if __name__ == "__main__":
    unittest.main(verbosity=2)
