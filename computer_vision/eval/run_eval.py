#!/usr/bin/env python3
"""WS05-08 (AVN-9): detector eval hook for WS-24. Runs the detector on an image folder and writes
precision and recall per class to a metrics JSON (schema: `metrics.schema.json` next to this file).

Two ways to get the detections, scored the same way:

    # Run the shipped ONNX model with the app's own decode path (needs onnxruntime + the model file)
    python computer_vision/eval/run_eval.py --images IMG_DIR --labels LBL_DIR --names names.json \
        --model android/app/src/main/assets/yolo11m_int8_coco_stock.onnx \
        --config android/app/src/main/resources/config/detector.json -o metrics.json

    # Score detections already dumped by another run, e.g. from the phone (no model needed)
    python computer_vision/eval/run_eval.py --images IMG_DIR --labels LBL_DIR --names names.json \
        --predictions PRED_DIR --config android/app/src/main/resources/config/detector.json -o metrics.json

- Ground truth: YOLO txt labels (`class cx cy w h`, normalised), one file per image with the same stem.
  `--names` is a JSON list of the label file's class names, in index order.
- `--predictions`: one JSON file per image stem, a list of `{label, confidence, x, y, w, h}` in pixels.
- Both ground truth and predictions go through the app's `classMap` (car -> transportation, ...), and
  only the app's `classes` are scored, because that is what the app actually tells the user.
- Matching: per image and class, greedy by descending confidence, IoU >= `--iou` (default 0.5), each
  ground-truth box used at most once.

Determinism: images are processed in sorted order, numbers are rounded, keys are sorted, and the
report holds no timestamps. The same input always gives byte-identical output, and `inputs_sha256`
identifies the input.

The decode path (letterbox, bounded class scores, confidence filter, NMS, classMap) is reused from
`verify_yolov8n_onnx_asset.py`, so it matches `YoloDecoder.kt`. Needs numpy and Pillow; onnxruntime
only with `--model`.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path

IMAGE_SUFFIXES = {".jpg", ".jpeg", ".png"}
SCHEMA_VERSION = "1.0"


def load_config(path: Path) -> dict:
    cfg = json.loads(path.read_text(encoding="utf-8"))
    return {
        "classes": list(cfg["classes"]),
        "class_map": dict(cfg.get("classMap", {})),
        "labels": list(cfg.get("labels", [])),
        "conf": float(cfg["confidenceThreshold"]),
        "nms_iou": float(cfg["nmsIouThreshold"]),
        "input_size": int(cfg["inputSize"]),
    }


def iou(a: dict, b: dict) -> float:
    ow = max(0.0, min(a["x"] + a["w"], b["x"] + b["w"]) - max(a["x"], b["x"]))
    oh = max(0.0, min(a["y"] + a["h"], b["y"] + b["h"]) - max(a["y"], b["y"]))
    overlap = ow * oh
    union = a["w"] * a["h"] + b["w"] * b["h"] - overlap
    return overlap / union if union > 0 else 0.0


def read_ground_truth(label_file: Path, names: list[str], width: int, height: int, cfg: dict) -> list[dict]:
    boxes = []
    if not label_file.exists():
        return boxes
    for line in label_file.read_text(encoding="utf-8").splitlines():
        parts = line.split()
        if len(parts) < 5:
            continue
        raw = names[int(parts[0])]
        label = cfg["class_map"].get(raw, raw)
        if label not in cfg["classes"]:
            continue
        cx, cy, w, h = (float(v) for v in parts[1:5])
        boxes.append({"label": label, "x": (cx - w / 2) * width, "y": (cy - h / 2) * height,
                      "w": w * width, "h": h * height})
    return boxes


def normalise_predictions(preds: list[dict], cfg: dict) -> list[dict]:
    out = []
    for p in preds:
        label = cfg["class_map"].get(p["label"], p["label"])
        if label in cfg["classes"] and float(p["confidence"]) >= cfg["conf"]:
            out.append({**p, "label": label, "confidence": float(p["confidence"])})
    return out


def match(preds: list[dict], truth: list[dict], iou_threshold: float, counts: dict) -> None:
    for cls in {d["label"] for d in preds} | {t["label"] for t in truth}:
        gts = [t for t in truth if t["label"] == cls]
        used = [False] * len(gts)
        c = counts.setdefault(cls, {"tp": 0, "fp": 0, "fn": 0})
        for p in sorted((d for d in preds if d["label"] == cls), key=lambda d: (-d["confidence"], d["x"], d["y"])):
            best, best_iou = -1, iou_threshold
            for i, g in enumerate(gts):
                if not used[i]:
                    v = iou(p, g)
                    if v >= best_iou:
                        best, best_iou = i, v
            if best >= 0:
                used[best] = True
                c["tp"] += 1
            else:
                c["fp"] += 1
        c["fn"] += used.count(False)


def onnx_predictor(model: Path, cfg: dict):
    import numpy as np
    import onnxruntime as ort

    sys.path.insert(0, str(Path(__file__).resolve().parent))
    from verify_yolov8n_onnx_asset import decode, letterbox, to_chw

    session = ort.InferenceSession(str(model), providers=["CPUExecutionProvider"])
    input_name = session.get_inputs()[0].name

    def predict(image):
        canvas, scale, pad_x, pad_y = letterbox(image, cfg["input_size"])
        output = np.asarray(session.run(None, {input_name: to_chw(canvas)})[0])[0]
        return decode(output, image.width, image.height, scale, pad_x, pad_y, set(cfg["classes"]),
                      cfg["conf"], cfg["nms_iou"], cfg["labels"], cfg["class_map"])

    return predict


def run(images: Path, labels: Path, names: list[str], cfg: dict, iou_threshold: float,
        predict=None, predictions: Path | None = None) -> dict:
    from PIL import Image

    if (predict is None) == (predictions is None):
        raise ValueError("give exactly one of a predictor (--model) or --predictions")
    files = sorted(p for p in images.iterdir() if p.suffix.lower() in IMAGE_SUFFIXES)
    digest = hashlib.sha256()
    counts: dict[str, dict] = {}
    for path in files:
        digest.update(path.name.encode())
        digest.update(path.read_bytes())
        label_file = labels / f"{path.stem}.txt"
        if label_file.exists():
            digest.update(label_file.read_bytes())
        with Image.open(path) as im:
            image = im.convert("RGB")
            truth = read_ground_truth(label_file, names, image.width, image.height, cfg)
            if predictions is not None:
                pred_file = predictions / f"{path.stem}.json"
                raw = json.loads(pred_file.read_text(encoding="utf-8")) if pred_file.exists() else []
                if pred_file.exists():
                    digest.update(pred_file.read_bytes())
            else:
                raw = predict(image)
        match(normalise_predictions(raw, cfg), truth, iou_threshold, counts)

    def ratio(a: int, b: int) -> float:
        return round(a / b, 4) if b else 0.0

    per_class = {}
    for cls in sorted(cfg["classes"]):
        c = counts.get(cls, {"tp": 0, "fp": 0, "fn": 0})
        per_class[cls] = {**c, "precision": ratio(c["tp"], c["tp"] + c["fp"]),
                          "recall": ratio(c["tp"], c["tp"] + c["fn"]), "support": c["tp"] + c["fn"]}
    tp = sum(c["tp"] for c in per_class.values())
    fp = sum(c["fp"] for c in per_class.values())
    fn = sum(c["fn"] for c in per_class.values())
    return {
        "schema_version": SCHEMA_VERSION,
        "images": len(files),
        "inputs_sha256": digest.hexdigest(),
        "iou_threshold": iou_threshold,
        "confidence_threshold": cfg["conf"],
        "source": "predictions" if predictions is not None else "onnx",
        "per_class": per_class,
        "overall": {"tp": tp, "fp": fp, "fn": fn,
                    "precision": ratio(tp, tp + fp), "recall": ratio(tp, tp + fn)},
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--images", type=Path, required=True)
    parser.add_argument("--labels", type=Path, required=True)
    parser.add_argument("--names", type=Path, required=True, help="JSON list of label-file class names")
    parser.add_argument("--config", type=Path, required=True, help="the app's detector.json")
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument("--model", type=Path)
    source.add_argument("--predictions", type=Path)
    parser.add_argument("--iou", type=float, default=0.5)
    parser.add_argument("-o", "--output", type=Path, required=True)
    args = parser.parse_args(argv)

    cfg = load_config(args.config)
    names = json.loads(args.names.read_text(encoding="utf-8"))
    predict = onnx_predictor(args.model, cfg) if args.model else None
    report = run(args.images, args.labels, names, cfg, args.iou, predict=predict, predictions=args.predictions)
    args.output.write_text(json.dumps(report, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(json.dumps(report["overall"], sort_keys=True))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
