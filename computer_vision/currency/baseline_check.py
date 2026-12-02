"""WS09-04 (AVN-69): a quick, reproducible currency baseline used as evidence for the Gate 2 go/no-go.

This is NOT the WS09-03 model (that is a MobileNetV3 classifier, owner Mahmoud). It answers a narrower
question for the decision: "with the data we have today, how separable are the six EGP classes, and what
does that say about the effort left?" Features are deliberately simple (HSV colour histogram + a tiny
grey thumbnail), the classifier is a logistic regression, and everything is seeded, so the same input
always gives the same numbers.

    python -m computer_vision.currency.baseline_check TRAIN_DIR TEST_DIR -o report.json

TRAIN_DIR / TEST_DIR use the fixture layout: one folder per class id (egp_5, egp_10, ...), one crop per
file. Build TRAIN_DIR from the Roboflow train split with
`python -m computer_vision.currency.tools import-roboflow EXPORT --map roboflow_egypt_banknote_map.json
-o TRAIN_DIR --splits train --crop`; TEST_DIR is the 578-crop fixture set (valid + test splits), so no
image is shared between the two. Photos stay out of Git; only this script and its report are committed.

Needs numpy, Pillow and scikit-learn.
"""

from __future__ import annotations

import argparse
import json
import pickle
import time
from pathlib import Path

import numpy as np
from PIL import Image

IMAGE_SUFFIXES = {".jpg", ".jpeg", ".png"}
THUMB = (24, 12)  # width, height of the grey thumbnail (landscape)
HSV_BINS = (16, 4, 4)
SEED = 0


def features(image: Image.Image) -> np.ndarray:
    """Colour histogram (HSV, 16x4x4, L1-normalised) + 24x12 grey thumbnail (0..1). Landscape first."""
    rgb = image.convert("RGB")
    if rgb.height > rgb.width:
        rgb = rgb.rotate(90, expand=True)
    hsv = np.asarray(rgb.resize((96, 48)).convert("HSV"), dtype=np.float32)
    hist, _ = np.histogramdd(
        hsv.reshape(-1, 3), bins=HSV_BINS, range=((0, 256), (0, 256), (0, 256))
    )
    hist = hist.ravel()
    hist /= max(hist.sum(), 1.0)
    thumb = np.asarray(rgb.convert("L").resize(THUMB), dtype=np.float32).ravel() / 255.0
    return np.concatenate([hist, thumb]).astype(np.float32)


def load_split(root: Path, classes: list[str] | None = None) -> tuple[np.ndarray, np.ndarray, list[str]]:
    classes = classes or sorted(p.name for p in root.iterdir() if p.is_dir())
    xs, ys = [], []
    for label, cls in enumerate(classes):
        folder = root / cls
        if not folder.is_dir():
            continue
        for path in sorted(folder.iterdir()):
            if path.suffix.lower() in IMAGE_SUFFIXES:
                with Image.open(path) as im:
                    xs.append(features(im))
                ys.append(label)
    return np.stack(xs), np.array(ys), classes


def run(train_dir: Path, test_dir: Path) -> dict:
    from sklearn.linear_model import LogisticRegression
    from sklearn.metrics import confusion_matrix, precision_recall_fscore_support

    x_train, y_train, classes = load_split(train_dir)
    x_test, y_test, _ = load_split(test_dir, classes)

    model = LogisticRegression(max_iter=3000, C=4.0, random_state=SEED)
    t0 = time.perf_counter()
    model.fit(x_train, y_train)
    train_s = time.perf_counter() - t0

    t0 = time.perf_counter()
    pred = model.predict(x_test)
    predict_ms_per_crop = (time.perf_counter() - t0) * 1000 / len(x_test)

    precision, recall, f1, support = precision_recall_fscore_support(
        y_test, pred, labels=list(range(len(classes))), zero_division=0
    )
    return {
        "what": "WS09-04 decision baseline (colour histogram + grey thumbnail, logistic regression); not the WS09-03 model",
        "train_dir_crops": int(len(y_train)),
        "test_dir_crops": int(len(y_test)),
        "classes": classes,
        "accuracy": round(float((pred == y_test).mean()), 4),
        "per_class": {
            cls: {
                "precision": round(float(precision[i]), 4),
                "recall": round(float(recall[i]), 4),
                "f1": round(float(f1[i]), 4),
                "support": int(support[i]),
            }
            for i, cls in enumerate(classes)
        },
        "confusion": confusion_matrix(y_test, pred, labels=list(range(len(classes)))).tolist(),
        "model_bytes": len(pickle.dumps(model)),
        "feature_dim": int(x_train.shape[1]),
        "train_seconds_laptop": round(train_s, 2),
        "predict_ms_per_crop_laptop": round(predict_ms_per_crop, 4),
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("train_dir", type=Path)
    parser.add_argument("test_dir", type=Path)
    parser.add_argument("-o", "--output", type=Path, required=True)
    args = parser.parse_args(argv)
    report = run(args.train_dir, args.test_dir)
    args.output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({k: report[k] for k in ("accuracy", "train_dir_crops", "test_dir_crops", "model_bytes")}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
