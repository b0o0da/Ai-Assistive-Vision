"""Checks that face_model_cost builds the paper's MobileFaceNet (no faces, no weights involved)."""

import unittest

from computer_vision.eval import face_model_cost


class FaceModelCostTest(unittest.TestCase):
    def test_architecture_matches_the_paper(self):
        model = face_model_cost.build_mobilefacenet()
        self.assertEqual(tuple(model.input_shape[1:]), (112, 112, 3))
        self.assertEqual(model.output_shape[-1], 128)
        # Paper: about 0.99M parameters; our build counts BatchNorm and PReLU too.
        self.assertTrue(900_000 < model.count_params() < 1_200_000, model.count_params())

    def test_report_has_the_numbers_the_gate_note_uses(self):
        report = face_model_cost.run(runs=5)
        for key in ("params", "tflite_fp16_bytes", "latency_ms_median", "latency_ms_p95", "not_measured"):
            self.assertIn(key, report)
        self.assertLess(report["tflite_fp16_bytes"], 10 * 1024 * 1024)
        self.assertIn("accuracy", report["not_measured"])


if __name__ == "__main__":
    unittest.main()
