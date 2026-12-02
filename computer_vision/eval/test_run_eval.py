"""Tests for the WS05-08 eval hook (synthetic images and labels only)."""

import json
import tempfile
import unittest
from pathlib import Path

from PIL import Image

from computer_vision.eval import run_eval

CONFIG = Path(__file__).resolve().parents[2] / "android/app/src/main/resources/config/detector.json"
NAMES = ["person", "car", "chair"]


def _dataset(root: Path) -> tuple[Path, Path, Path]:
    images, labels, preds = root / "images", root / "labels", root / "preds"
    for d in (images, labels, preds):
        d.mkdir()
    # img_a: one person (found) and one car (found as "car", scored as transportation).
    Image.new("RGB", (200, 100), (90, 90, 90)).save(images / "img_a.png")
    (labels / "img_a.txt").write_text("0 0.25 0.5 0.2 0.6\n1 0.75 0.5 0.3 0.4\n", encoding="utf-8")
    (preds / "img_a.json").write_text(json.dumps([
        {"label": "person", "confidence": 0.9, "x": 30, "y": 20, "w": 40, "h": 60},
        {"label": "car", "confidence": 0.8, "x": 120, "y": 30, "w": 60, "h": 40},
    ]), encoding="utf-8")
    # img_b: a chair the detector missed, a false person, and a low-confidence box that is ignored.
    Image.new("RGB", (200, 100), (60, 60, 60)).save(images / "img_b.png")
    (labels / "img_b.txt").write_text("2 0.5 0.5 0.2 0.4\n", encoding="utf-8")
    (preds / "img_b.json").write_text(json.dumps([
        {"label": "person", "confidence": 0.7, "x": 0, "y": 0, "w": 20, "h": 20},
        {"label": "chair", "confidence": 0.1, "x": 80, "y": 30, "w": 40, "h": 40},
    ]), encoding="utf-8")
    return images, labels, preds


class RunEvalTest(unittest.TestCase):
    def _run(self, root: Path) -> dict:
        images, labels, preds = _dataset(root)
        cfg = run_eval.load_config(CONFIG)
        return run_eval.run(images, labels, NAMES, cfg, 0.5, predictions=preds)

    def test_precision_and_recall_per_class(self):
        with tempfile.TemporaryDirectory() as tmp:
            report = self._run(Path(tmp))
        self.assertEqual(report["images"], 2)
        self.assertEqual(report["per_class"]["person"], {"tp": 1, "fp": 1, "fn": 0, "precision": 0.5, "recall": 1.0, "support": 1})
        self.assertEqual(report["per_class"]["transportation"]["tp"], 1)  # car scored through classMap
        self.assertEqual(report["per_class"]["chair"], {"tp": 0, "fp": 0, "fn": 1, "precision": 0.0, "recall": 0.0, "support": 1})
        self.assertEqual(report["overall"], {"tp": 2, "fp": 1, "fn": 1, "precision": 0.6667, "recall": 0.6667})

    def test_eval_hook_determinism(self):
        outputs = []
        for _ in range(2):
            with tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                out = root / "metrics.json"
                images, labels, preds = _dataset(root)
                names = root / "names.json"
                names.write_text(json.dumps(NAMES), encoding="utf-8")
                run_eval.main(["--images", str(images), "--labels", str(labels), "--names", str(names),
                               "--predictions", str(preds), "--config", str(CONFIG), "-o", str(out)])
                outputs.append(out.read_bytes())
        self.assertEqual(outputs[0], outputs[1])

    def test_report_matches_schema(self):
        import jsonschema  # dev dependency already used by scripts/validate_contracts.py

        schema = json.loads((Path(run_eval.__file__).parent / "metrics.schema.json").read_text(encoding="utf-8"))
        with tempfile.TemporaryDirectory() as tmp:
            jsonschema.validate(self._run(Path(tmp)), schema)


if __name__ == "__main__":
    unittest.main()
