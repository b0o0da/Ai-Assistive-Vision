# Gate 2: faces go/no-go (WS08-10, AVN-209)

1 Dec 2026 · Owner: Marwan · Status: **Decided by the owner: no-go at Gate 2** (to be confirmed at the Gate 2 review)
Inputs: `docs/face-model-spike.md` (AVN-137); `FaceEmbedder` interface and fake (AVN-138, PR #85).

Faces (WS-08) are a **Should** tier. Under Notion's "CUT LADDER 2" they are dropped if Gate 2 is no-go. The spike
set five criteria, and a candidate is **go** only if all of them hold. This note fills them in with what could
be measured on 1 Dec 2026.

## Measured
`computer_vision/eval/face_model_cost.py` builds MobileFaceNet from the paper (arXiv 1804.07573, Table 1) with
**random weights**. Size and speed depend on the architecture, not on the weight values. No face images and no
pretrained weights were used. Report: `computer_vision/eval/face_model_cost.json`.

| | MobileFaceNet (128-d) |
|---|---|
| Parameters | 1,022,720 (paper: ~1M, so the build matches) |
| TFLite float32 | 3.94 MB |
| TFLite float16 | **1.99 MB** |
| Latency, laptop CPU (TFLite, 4 threads, 50 runs after warm-up) | median **3.4 ms**, p95 3.9 ms |
| Latency on the team phone | **not measured**: there is no phone yet |
| Accuracy / FAR / FRR on fixtures | **not measured**: there are no licensed pretrained weights and no consented face set; AVN-139 (on-device embedding, Mahmoud) has not started |

## Criteria from the spike
| # | Criterion | Status |
|---|---|---|
| 1 | Licence of the exact weight file allows our use, including a public demo | **Not met**: no weight file with a confirmed permissive licence has been chosen. InsightFace/ArcFace weights are non-commercial only. |
| 2 | Size ≤ 10 MB on the phone | **Met** by the architecture (2.0 MB fp16) |
| 3 | Phone latency median ≤ 100 ms, p95 ≤ 150 ms | **Not measured** on a phone. The laptop shows 3.4 ms, so the architecture is cheap, but the phone number is what counts. |
| 4 | FAR ≤ 1 %, FRR ≤ 20 % on the volunteer set | **Not measured**: no weights, no consented set |
| 5 | Runs fully on the phone; only embeddings leave it | Met by design (contract and `FaceEmbedder`) |

The spike's own rule says: "If no candidate passes 1–3 by the Gate 2 review: no-go". Criterion 1 is not met and
criterion 3 has not been measured.

## Recommendation and decision
**No-go for faces at Gate 2.**
- Gate 2 claims detection, warnings, read text, wake word and STT, not faces.
- The faces tasks after Gate 2 that the cut ladder marks conditional (WS08-04, -05, -08 and the volunteer
  test) stay **cut until the reopen rule below is met**.
- The `FaceEmbedder` fake stays in the app, and nothing is spoken about faces.

**Reopen rule** (at Gate 3 planning) — all of these must hold:
1. A MobileFaceNet weight file whose licence and training-data terms allow a public demo is found and logged in the licence log.
2. Its phone latency meets criterion 3 on the team phone.
3. FAR ≤ 1 % is shown on a consented volunteer set, using embeddings only.

The architecture cost above shows that size and speed are not the obstacle. The blockers are the licence and the phone.

## What this note does not claim
- No accuracy number. Any number without trained weights and consented faces would be made up.
- No phone latency. The laptop figure only shows the architecture's cost.
