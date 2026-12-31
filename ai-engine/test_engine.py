import datetime
import os
import tempfile
import unittest
from unittest.mock import patch

import numpy as np

from app import _has_job_errors, _query_score_table
from collector import _fetch_amedas_day
from config import ALL_SOURCES, GLOBAL_MODELS
from db import get_conn, init_db
from trainer import _build_features_for_record, compute_confidence, predict_day_from_smap, train_all_cities


class TestAstraAuditFixes(unittest.TestCase):
    def test_s4_rain_feature_no_train_serve_skew(self):
        """重要度S: 世界4モデルは precip_prob の有無で降水特徴量が変わらないこと（学習時と予測時の意味統一）"""
        smap_train = {m: {"precip_mm": 1.0} for m in GLOBAL_MODELS}
        smap_live = {m: {"precip_mm": 1.0, "precip_prob": 80.0} for m in GLOBAL_MODELS}

        x_tr, p_tr = _build_features_for_record(smap_train, "2026-12-30", "rain", GLOBAL_MODELS)
        x_lv, p_lv = _build_features_for_record(smap_live, "2026-12-30", "rain", GLOBAL_MODELS)

        self.assertIsNotNone(x_tr)
        self.assertTrue(np.allclose(x_tr, x_lv), f"Train/serve skew detected: {x_tr} vs {x_lv}")
        self.assertAlmostEqual(p_tr["jma_seamless"], np.log1p(1.0) / np.log1p(25.0), places=5)

        # 国内3社は precip_prob / 100.0 を専用スロットで使う
        smap_v2 = dict(smap_live)
        smap_v2["weathernews"] = {"precip_prob": 70.0}
        smap_v2["yahoo"] = {"precip_prob": 60.0}
        smap_v2["tenki"] = {"precip_prob": 80.0}
        x_v2, p_v2 = _build_features_for_record(smap_v2, "2026-12-30", "rain", ALL_SOURCES)
        self.assertAlmostEqual(p_v2["weathernews"], 0.70, places=5)
        self.assertAlmostEqual(p_v2["jma_seamless"], np.log1p(1.0) / np.log1p(25.0), places=5)

    def test_a1_amedas_missing_data_guard(self):
        """重要度A: 気温1件・降水0件の欠測データは拒否(None)され、「雨なし0mm」と誤記録されないこと"""
        fake_block = {
            "20261230120000": {"temp": [11.0, 0]},  # 気温1件のみ・降水キーなし
        }
        with patch("collector._get_json", return_value=fake_block):
            res = _fetch_amedas_day("62051", datetime.date(2026, 12, 30))
        self.assertIsNone(res, "1-sample missing observation must be rejected")

        # 気温は十分(120件)だが降水が欠測(5時間のみ)の場合: 気温は有効、降水は None
        partial_block = {}
        for hh in range(20):
            for mm in (0, 10, 20, 30, 40, 50):
                if hh == 0 and mm == 0:
                    continue
                ts = f"20261230{hh:02d}{mm:02d}00"
                row = {"temp": [10.0 + hh * 0.2, 0]}
                if mm == 0 and hh <= 5:
                    row["precipitation1h"] = [0.0, 0]
                partial_block[ts] = row
        with patch("collector._get_json", side_effect=lambda url, timeout=12: partial_block if "_00.json" in url else {}):
            res2 = _fetch_amedas_day("62051", datetime.date(2026, 12, 30))
        self.assertIsNotNone(res2)
        self.assertIsNotNone(res2["obs_tmax"])
        self.assertIsNone(res2["obs_precip_sum"])
        self.assertIsNone(res2["obs_rain_1mm"])

    def test_a2_confidence_low_and_rain_spread(self):
        """重要度A: 極端な気温差(0,10,20,30℃)および雨予報の割れで信頼度が low になること"""
        extreme_spread = float(np.std([0.0, 10.0, 20.0, 30.0]))
        self.assertEqual(compute_confidence(extreme_spread, 5.0, 4), "low")
        # 気温一致でも雨予報が割れていれば low
        self.assertEqual(compute_confidence(0.3, 45.0, 4), "low")
        # 両方一致かつ4モデル以上なら high
        self.assertEqual(compute_confidence(0.5, 10.0, 4), "high")
        # モデル不足なら low
        self.assertEqual(compute_confidence(0.2, 5.0, 2), "low")

    def test_s1_backtest_vs_live_separation_and_zero_mae_sort(self):
        """重要度S: 過去検証スコアは backtest_scores にのみ保存され、daily_scores は汚染されない。0.00℃が1位になること"""
        with tempfile.TemporaryDirectory() as td:
            db_path = os.path.join(td, "test.db")
            init_db(db_path)

            # 40日分の合成データで学習実行（ai_predictions は 0件）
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
                self.assertEqual(live_ai, 0, "daily_scores must NOT contain backtest ai_blend rows")
                self.assertGreater(bt_ai, 0, "backtest_scores should contain unseen holdout ai_blend rows")

                # 0.00℃ MAE ソートバグ検証
                conn.execute(
                    "INSERT INTO daily_scores (city_id, target_date, lead_days, source_id, abs_err_tmax, abs_err_tmin) VALUES ('amagasaki', '2026-12-30', 1, 'ai_blend', 0.0, 0.0)"
                )
                conn.execute(
                    "INSERT INTO daily_scores (city_id, target_date, lead_days, source_id, abs_err_tmax, abs_err_tmin) VALUES ('amagasaki', '2026-12-30', 1, 'gfs_seamless', 0.5, 0.5)"
                )
                rk = _query_score_table(conn, "daily_scores", "amagasaki", 1, "2026-12-01")
                self.assertEqual(rk[0]["sourceId"], "ai_blend", f"0.00C MAE must rank #1, got: {rk}")
                self.assertEqual(rk[0]["maeTmax"], 0.0)

    def test_no_fake_error_band_without_model_and_partial_job_detection(self):
        """モデル未学習時は誤差幅 None を返し固定値を偽装しない。部分エラーを検知する。"""
        res = predict_day_from_smap({}, {}, "2026-12-31", lead_days=1)
        self.assertIsNone(res["tmax_err"])
        self.assertIsNone(res["tmin_err"])
        self.assertEqual(res["confidence"], "low")
        self.assertTrue(_has_job_errors({"saved": 10, "errors": ["foo"]}))
        self.assertTrue(_has_job_errors({"saved": 0, "errors": []}))
        self.assertFalse(_has_job_errors({"saved": 11, "errors": []}))


if __name__ == "__main__":
    unittest.main(verbosity=2)
