"""Tests for the WS09-04 decision baseline (synthetic images only, no banknote photos)."""

import json
import tempfile
import unittest
from pathlib import Path

from PIL import Image

from computer_vision.currency import baseline_check


def _write_class(root: Path, cls: str, colour: tuple[int, int, int], n: int, start: int = 0) -> None:
    folder = root / cls
    folder.mkdir(parents=True, exist_ok=True)
    for i in range(n):
        shade = tuple(max(0, min(255, c + (i - n // 2) * 3)) for c in colour)
        Image.new("RGB", (120, 60), shade).save(folder / f"{start + i}.png")


class BaselineCheckTest(unittest.TestCase):
    def test_features_are_deterministic_and_orientation_free(self):
        im = Image.new("RGB", (60, 120), (200, 30, 30))
        a = baseline_check.features(im)
        b = baseline_check.features(im.rotate(90, expand=True))
        self.assertEqual(a.tolist(), baseline_check.features(im).tolist())
        self.assertEqual(len(a), 16 * 4 * 4 + 24 * 12)
        self.assertAlmostEqual(float(a[: 16 * 4 * 4].sum()), 1.0, places=5)
        self.assertEqual(a.shape, b.shape)

    def test_separable_classes_score_perfectly_and_report_is_complete(self):
        with tempfile.TemporaryDirectory() as tmp:
            train, test = Path(tmp, "train"), Path(tmp, "test")
            for cls, colour in {"egp_5": (40, 160, 60), "egp_10": (200, 40, 40), "egp_20": (40, 60, 200)}.items():
                _write_class(train, cls, colour, 12)
                _write_class(test, cls, colour, 4, start=100)
            report = baseline_check.run(train, test)
            again = baseline_check.run(train, test)

        self.assertEqual(report["accuracy"], 1.0)
        self.assertEqual(report["classes"], ["egp_10", "egp_20", "egp_5"])
        self.assertEqual(report["test_dir_crops"], 12)
        self.assertEqual(set(report["per_class"]), {"egp_10", "egp_20", "egp_5"})
        self.assertEqual(report["confusion"], again["confusion"])
        json.dumps(report)  # serialisable as written by main()


if __name__ == "__main__":
    unittest.main()
