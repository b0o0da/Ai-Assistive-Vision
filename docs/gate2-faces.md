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
| Latency, laptop CPU (fp32) (TFLite, 4 threads, 50 runs after warm-up, nearest-rank p95) | median **3.4 ms**, p95 3.9 ms on 1 Dec (the reviewer's rerun also gave about 3 ms); 6.7–7.6 ms median, p95 9.3–10.8 ms on 4 Dec, when the laptop was busier. The JSON report holds the 4 Dec run. |
| Latency on the team phone | **not measured**: there is no phone yet |
| Accuracy / FAR / FRR on fixtures | **not measured**: there are no licensed pretrained weights and no consented face set; AVN-139 (on-device embedding, Mahmoud) has not started |

## Criteria from the spike
| # | Criterion | Status |
|---|---|---|
| 1 | Licence of the exact weight file allows our use, including a public demo | **Not met**: no weight file with a confirmed permissive licence has been chosen. InsightFace/ArcFace weights are non-commercial only. |
| 2 | Size ≤ 10 MB on the phone | **Met** by the architecture (2.0 MB fp16) |
| 3 | Phone latency median ≤ 100 ms, p95 ≤ 150 ms | **Not measured** on a phone. The laptop shows 3–8 ms (fp32), so the architecture is cheap, but the phone number is what counts. |
| 4 | FAR ≤ 1 %, FRR ≤ 20 % on the volunteer set | **Not measured**: no weights, no consented set |
| 5 | Runs fully on the phone; only embeddings leave it | Met by design (contract and `FaceEmbedder`) |

The spike's own rule says: "If no candidate passes 1–3 by the Gate 2 review: no-go". Criterion 1 is not met and
criterion 3 has not been measured.

## Recommendation and decision
**No-go for faces at Gate 2.**
- Gate 2 claims detection, warnings, read text, wake word and STT, not faces.
- The `FaceEmbedder` fake stays in the app, and nothing is spoken about faces.

Every WS-08 task and what the no-go does to it:

| Key | Task | Planned | After the no-go |
|---|---|---|---|
| WS08-01 | Face-embedding model spike (AVN-137) | before Gate 2 | Stays open. Its licence check is reopen item 1, and its phone timing is item 2. |
| WS08-02 | `FaceEmbedder` interface, fake and fixture crops (AVN-138) | wk 2 | Kept as built. The fake is what the app runs. |
| WS08-03 | On-device face embedding with TFLite (AVN-139) | starts 16 Dec | **Paused: it does not start on 16 Dec.** It needs a weight file that passes reopen item 1, and none exists yet. Its 14 h go back to Gate 3 capacity. It is the first task to restart if the reopen rule is met. |
| WS08-04 | Enrol flow with consent and sample capture | wk 8 | Cut until the reopen rule is met |
| WS08-05 | Match threshold and unknown handling | wk 7 | Cut until the reopen rule is met |
| WS08-06 | Encrypted local cache for known-person embeddings | wk 7 | Cut until the reopen rule is met |
| WS08-07 | Face deletion flow, one person and all | wk 8 | Cut until the reopen rule is met |
| WS08-08 | Face result into the engine, known and unknown phrasing | wk 9 | Cut until the reopen rule is met |
| WS08-09 | Enrol, match and delete with an opted-in volunteer | wk 9 | Cut until the reopen rule is met |
| WS08-10 | This note (AVN-209) | wk 5 | Done once merged |

**Reopen rule** (at Gate 3 planning) — all of these must hold:
1. A MobileFaceNet weight file whose licence and training-data terms allow a public demo is found and logged in the licence log.
2. Its phone latency meets criterion 3 on the team phone.
3. FAR ≤ 1 % is shown on a consented volunteer set, using embeddings only.

The architecture cost above shows that size and speed are not the obstacle. The blockers are the licence and the phone.

## What this note does not claim
- No accuracy number. Any number without trained weights and consented faces would be made up.
- No phone latency. The laptop figure only shows the architecture's cost.

## After the Gate 2 review
If the review confirms the no-go, record it in `docs/decisions/` and add it to "As built" in `docs/architecture.md`.
