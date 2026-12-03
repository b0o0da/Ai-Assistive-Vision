"""WS08-10 (AVN-209): measure the compute cost of the MobileFaceNet architecture for the Gate 2 face note.

No face images and no pretrained weights are used. The network is built from the MobileFaceNets paper
(arXiv 1804.07573, Table 1) with random weights, because size and latency depend on the architecture, not on
the weight values. What this measures:

- parameter count and TFLite file size (float32 and float16)
- TFLite CPU latency of the float32 model on this machine for one 112x112 face (median and nearest-rank
  p95 over N runs after warm-up)

What it can NOT measure: accuracy, FAR or FRR (that needs licensed pretrained weights and consented faces),
or the latency on the team phone (no phone yet). Inputs are random noise; nothing is stored except the
JSON report.

    python computer_vision/eval/face_model_cost.py -o face_model_cost.json [--runs 50]

Needs TensorFlow and NumPy at the versions pinned in computer_vision/export/requirements.txt.
"""

from __future__ import annotations

import argparse
import json
import os
import math
import platform
import time
from pathlib import Path

import numpy as np

SEED = 0
# (expansion t, channels c, repeats n, first stride s) from the MobileFaceNets paper, Table 1.
BOTTLENECKS = [(2, 64, 5, 2), (4, 128, 1, 2), (2, 128, 6, 1), (4, 128, 1, 2), (2, 128, 2, 1)]


def build_mobilefacenet(embedding: int = 128):
    import tensorflow as tf
    from tensorflow.keras import layers

    def conv_bn(x, filters, kernel, stride, act=True, depthwise=False, padding="same"):
        if depthwise:
            x = layers.DepthwiseConv2D(kernel, stride, padding=padding, use_bias=False)(x)
        else:
            x = layers.Conv2D(filters, kernel, stride, padding=padding, use_bias=False)(x)
        x = layers.BatchNormalization()(x)
        return layers.PReLU(shared_axes=[1, 2])(x) if act else x

    def bottleneck(x, t, c, stride):
        inp = x
        x = conv_bn(x, x.shape[-1] * t, 1, 1)
        x = conv_bn(x, None, 3, stride, depthwise=True)
        x = conv_bn(x, c, 1, 1, act=False)
        if stride == 1 and inp.shape[-1] == c:
            x = layers.Add()([inp, x])
        return x

    inputs = tf.keras.Input((112, 112, 3))
    x = conv_bn(inputs, 64, 3, 2)
    x = conv_bn(x, None, 3, 1, depthwise=True)
    for t, c, n, s in BOTTLENECKS:
        for i in range(n):
            x = bottleneck(x, t, c, s if i == 0 else 1)
    x = conv_bn(x, 512, 1, 1)
    x = conv_bn(x, None, 7, 1, act=False, depthwise=True, padding="valid")  # global depthwise conv
    x = layers.Conv2D(embedding, 1, use_bias=False)(x)
    x = layers.BatchNormalization()(x)
    x = layers.Flatten()(x)
    return tf.keras.Model(inputs, x, name="mobilefacenet")


def tflite_bytes(model, fp16: bool) -> bytes:
    import tensorflow as tf

    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    if fp16:
        converter.optimizations = [tf.lite.Optimize.DEFAULT]
        converter.target_spec.supported_types = [tf.float16]
    return converter.convert()


def time_tflite(flatbuffer: bytes, runs: int, warmup: int = 10) -> list[float]:
    import tensorflow as tf

    interpreter = tf.lite.Interpreter(model_content=flatbuffer, num_threads=4)
    interpreter.allocate_tensors()
    inp = interpreter.get_input_details()[0]
    out = interpreter.get_output_details()[0]
    rng = np.random.default_rng(SEED)
    times = []
    for i in range(warmup + runs):
        face = rng.random((1, 112, 112, 3), dtype=np.float32)
        interpreter.set_tensor(inp["index"], face)
        t0 = time.perf_counter()
        interpreter.invoke()
        elapsed = (time.perf_counter() - t0) * 1000
        _ = interpreter.get_tensor(out["index"])
        if i >= warmup:
            times.append(elapsed)
    return times


def run(runs: int = 50) -> dict:
    import tensorflow as tf

    tf.random.set_seed(SEED)
    model = build_mobilefacenet()
    fp32 = tflite_bytes(model, fp16=False)
    fp16 = tflite_bytes(model, fp16=True)
    times = sorted(time_tflite(fp32, runs))
    out_dim = int(model.output_shape[-1])
    return {
        "what": "MobileFaceNet architecture cost, random weights (no faces, no pretrained weights)",
        "paper": "arXiv 1804.07573",
        "input": [112, 112, 3],
        "embedding_dim": out_dim,
        "params": int(model.count_params()),
        "tflite_fp32_bytes": len(fp32),
        "tflite_fp16_bytes": len(fp16),
        "latency_model": "fp32",
        "latency_runs": runs,
        "latency_ms_median": round(times[len(times) // 2], 2),
        "latency_ms_p95": round(times[math.ceil(len(times) * 0.95) - 1], 2),
        "latency_ms_max": round(times[-1], 2),
        "machine": f"{platform.system()} {platform.machine()}, {os.cpu_count()} logical CPUs, TFLite CPU, 4 threads",
        "tensorflow": tf.__version__,
        "not_measured": ["accuracy", "FAR", "FRR", "phone latency"],
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("-o", "--output", type=Path, required=True)
    parser.add_argument("--runs", type=int, default=50)
    args = parser.parse_args(argv)
    report = run(args.runs)
    args.output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
