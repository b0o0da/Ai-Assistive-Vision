#!/usr/bin/env python3
"""Expand the frozen `avn_general` training split with more real local COCO train2017 data.

This is the local (no-Colab) equivalent of train_yolo_colab.ipynb's "Option F -- Accuracy
expansion": the earlier fine-tune attempt (`detector-general-finetune-superseded`,
models/manifest.json) used only ~150 images per raw COCO class (~1.5k images total) and ended up
*worse* than the stock pretrained weights it was meant to replace (held-out mAP50-95 0.387 vs the
stock model's real, locally-measured 0.6196 -- computer_vision/eval/map_eval_report.md). The
project's own diagnosis was data starvation, not a bad architecture choice.

This script does NOT re-run build_general_dataset.py (the current, already-frozen train/val/test
split is left exactly as it is -- val and test stay untouched, so any new model trained on the
expanded train split is still measured against the same held-out images). It only ADDS more
training images, class-stratified, sampled from the real local COCO train2017 files already on
this machine (no network download needed -- unlike the Colab notebook, which had to fetch over
HTTP because Colab has no local COCO copy).

Preprocessing/quality checks (the "good preprocessing" this expansion adds, not present in the
original build_general_dataset.py sampling):
  - Images already used anywhere in avn_general (train, val OR test) are never re-selected --
    correctness, not just non-duplication: re-adding a val/test image under a new train-side name
    would leak held-out data into training.
  - COCO `iscrowd` annotations are dropped (a crowd region, not a single tight instance box).
  - An image whose own recorded width or height is below MIN_IMAGE_SIDE_PX is skipped entirely
    (thumbnail-grade images add near-zero training signal and some are corrupt crops).
  - A box smaller than MIN_BOX_SIDE_PX in either pixel dimension is dropped (COCO occasionally
    has slivers/annotation noise at this scale); an image left with zero boxes after that is
    treated as unlabeled for this class and not counted as a positive for it.

Run: python3 computer_vision/training/expand_general_dataset.py
"""
from __future__ import annotations

import json
import random
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
COCO_ROOT = ROOT / "datasets/data/detection/coco"
ANNOTATIONS = COCO_ROOT / "annotations/annotations/instances_train2017.json"
TRAIN_IMAGES_DIR = COCO_ROOT / "train2017"
OUTPUT_ROOT = ROOT / "datasets/prepared/avn_general"

GENERAL_CLASSES = [
    "person", "transportation", "pothole",
    "bench", "chair", "fire hydrant", "stop sign", "parking meter",
]
COCO_CLASS_TO_TARGET = {
    "person": "person", "bicycle": "transportation", "car": "transportation",
    "motorcycle": "transportation", "bus": "transportation", "truck": "transportation",
    "bench": "bench", "chair": "chair", "fire hydrant": "fire hydrant",
    "stop sign": "stop sign", "parking meter": "parking meter",
}

MAX_EXTRA_IMAGES_PER_COCO_CLASS = 2500  # per RAW COCO category, same cap Option F uses
BACKGROUND_IMAGES = 500
MIN_IMAGE_SIDE_PX = 64
MIN_BOX_SIDE_PX = 4
SPLIT_SEED = 1337 + 1  # Option F's SPLIT_SEED + 1, so this is a distinct but reproducible sample


def reserved_stems() -> set[str]:
    """Every COCO filename stem already used anywhere in the frozen train/val/test split --
    never resample these, whichever split they are in (see module docstring: this is a
    correctness guard against val/test leakage, not just de-duplication)."""
    reserved = set()
    for split in ("train", "val", "test"):
        for image_path in (OUTPUT_ROOT / "images" / split).glob("avn_coco_*"):
            reserved.add(image_path.stem.removeprefix("avn_coco_") + ".jpg")
    return reserved


def main() -> None:
    print(f"Loading {ANNOTATIONS} ...")
    coco = json.loads(ANNOTATIONS.read_text())
    images_by_id = {item["id"]: item for item in coco["images"]}
    category_names = {item["id"]: item["name"] for item in coco["categories"]}
    category_to_target_idx = {
        cid: GENERAL_CLASSES.index(COCO_CLASS_TO_TARGET[name])
        for cid, name in category_names.items() if name in COCO_CLASS_TO_TARGET
    }

    boxes_by_image: dict[int, list[tuple[int, float, float, float, float]]] = defaultdict(list)
    image_ids_by_category: dict[int, set[int]] = defaultdict(set)
    dropped_crowd = dropped_tiny_box = 0
    for ann in coco["annotations"]:
        cid = ann["category_id"]
        if cid not in category_to_target_idx:
            continue
        if ann.get("iscrowd", 0):
            dropped_crowd += 1
            continue
        x, y, w, h = ann["bbox"]  # COCO: top-left x/y, width, height, in pixels
        if w < MIN_BOX_SIDE_PX or h < MIN_BOX_SIDE_PX:
            dropped_tiny_box += 1
            continue
        image = images_by_id[ann["image_id"]]
        iw, ih = image["width"], image["height"]
        cx, cy, nw, nh = (x + w / 2) / iw, (y + h / 2) / ih, w / iw, h / ih
        boxes_by_image[ann["image_id"]].append((category_to_target_idx[cid], cx, cy, nw, nh))
        image_ids_by_category[cid].add(ann["image_id"])

    print(f"Dropped {dropped_crowd} iscrowd annotations, {dropped_tiny_box} boxes under "
          f"{MIN_BOX_SIDE_PX}px.")

    reserved = reserved_stems()
    print(f"{len(reserved)} COCO images already used in the frozen train/val/test split "
          f"(excluded from new sampling).")

    def usable(image_id: int) -> bool:
        image = images_by_id[image_id]
        if f"{image['file_name']}" in reserved:
            return False
        if image["width"] < MIN_IMAGE_SIDE_PX or image["height"] < MIN_IMAGE_SIDE_PX:
            return False
        if not (TRAIN_IMAGES_DIR / image["file_name"]).is_file():
            return False
        return bool(boxes_by_image[image_id])  # at least one surviving (non-crowd, non-tiny) box

    rng = random.Random(SPLIT_SEED)
    selected_ids: set[int] = set()
    per_class_added: dict[str, int] = {}
    for cid, target_idx in category_to_target_idx.items():
        name = category_names[cid]
        candidates = [i for i in image_ids_by_category[cid] if usable(i)]
        rng.shuffle(candidates)
        before = len(selected_ids)
        for image_id in candidates:
            if len(selected_ids) - before >= MAX_EXTRA_IMAGES_PER_COCO_CLASS:
                break
            selected_ids.add(image_id)
        per_class_added[name] = len(selected_ids) - before

    print("\nNew images added per raw COCO class (an image already added for an earlier class "
          "is not re-added, so later classes may show fewer *new* additions even with a full "
          "2500-candidate pool):")
    for name, count in per_class_added.items():
        print(f"  {name:16s} +{count}")
    print(f"Total positive images selected: {len(selected_ids)}")

    # Background: images with none of the target classes at all, i.e. absent from every
    # image_ids_by_category set, so the model also learns what is NOT a target object.
    all_positive_ids = set()
    for ids in image_ids_by_category.values():
        all_positive_ids |= ids
    all_ids = list(images_by_id.keys())
    rng.shuffle(all_ids)
    background_ids: list[int] = []
    for image_id in all_ids:
        if len(background_ids) >= BACKGROUND_IMAGES:
            break
        if image_id in all_positive_ids or image_id in selected_ids:
            continue
        image = images_by_id[image_id]
        if f"{image['file_name']}" in reserved:
            continue
        if image["width"] < MIN_IMAGE_SIDE_PX or image["height"] < MIN_IMAGE_SIDE_PX:
            continue
        if not (TRAIN_IMAGES_DIR / image["file_name"]).is_file():
            continue
        background_ids.append(image_id)
    print(f"Background (no target class) images selected: {len(background_ids)}")

    image_out = OUTPUT_ROOT / "images" / "train"
    label_out = OUTPUT_ROOT / "labels" / "train"
    image_out.mkdir(parents=True, exist_ok=True)
    label_out.mkdir(parents=True, exist_ok=True)

    written = 0
    for image_id in list(selected_ids) + background_ids:
        image = images_by_id[image_id]
        stem = Path(image["file_name"]).stem
        name = f"avn_coco_extra_{stem}"
        image_link = image_out / f"{name}.jpg"
        if image_link.exists() or image_link.is_symlink():
            continue  # already added by an earlier run; do not overwrite
        image_link.symlink_to((TRAIN_IMAGES_DIR / image["file_name"]).resolve())
        boxes = boxes_by_image.get(image_id, [])
        lines = [f"{idx} {cx:.6f} {cy:.6f} {w:.6f} {h:.6f}" for idx, cx, cy, w, h in boxes]
        (label_out / f"{name}.txt").write_text("\n".join(lines) + ("\n" if lines else ""))
        written += 1

    print(f"\nMaterialized {written} new train images under {image_out} (symlinks, no copies).")
    print(f"val/images and test/images were NOT touched -- still the original frozen split.")

    new_total = len(list(image_out.glob("*.jpg")))
    manifest_path = OUTPUT_ROOT / "MANIFEST.json"
    manifest = json.loads(manifest_path.read_text())
    manifest.setdefault("expansions", []).append({
        "script": "expand_general_dataset.py",
        "source": "COCO train2017 (local, no download)",
        "max_extra_images_per_coco_class": MAX_EXTRA_IMAGES_PER_COCO_CLASS,
        "background_images_added": len(background_ids),
        "min_image_side_px": MIN_IMAGE_SIDE_PX,
        "min_box_side_px": MIN_BOX_SIDE_PX,
        "split_seed": SPLIT_SEED,
        "new_images_written": written,
        "train_total_after": new_total,
    })
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n")
    print(f"train/images total after expansion: {new_total}")
    print("MANIFEST.json updated.")


if __name__ == "__main__":
    main()
