# Currency recognition: Gate 2 go/no-go (WS09-04, AVN-69)

1 Dec 2026 · Owner: Marwan · Status: **Decided by the owner: no-go at Gate 2** (to be confirmed at the Gate 2 review)
Contract impact: none

## Context
- Currency recognition (WS-09) is a **Should**. Architecture.md puts it in the cut order before faces, and the
  Notion cut ladder says "drop with faces/currency if G2 is no-go".
- A wrong denomination is a **money error** for a blind user, so a weak classifier is worse than none.
- Gate 2 (end of week 5) asks for evidence on accuracy, size and remaining effort.

## Evidence (measured 1 Dec 2026, laptop)
**Data available today** (WS09-02, PR #68):
- 578 fixture crops plus 3,979 training crops from Roboflow "Egypt banknote" v1 (CC BY 4.0).
- They are **synthetic composites**: cut-out notes pasted on unrelated photos and stretched to 640x640.
  There is **no angle variety** and **no own phone photos**, and the labels have had an AI check only, not a human one.

**Trained model (WS09-03, MobileNetV3, owner Mahmoud):** not started. Notion AVN-68 is still Backlog, and there
is no branch.

**Decision baseline** (`computer_vision/currency/baseline_check.py`, report in `computer_vision/currency/baseline_report.json`):
- Setup: HSV colour histogram + 24x12 grey thumbnail, logistic regression, seeded.
- Trained on the 3,979 train-split crops and tested on the 578 fixture crops (valid + test splits, no shared images).

| | Result |
|---|---|
| Accuracy (6 classes) | **60.6 %** |
| Worst class | egp_20: precision 0.42, recall 0.40 (mostly confused with egp_100 and egp_5) |
| Best classes | egp_10 0.71 / 0.71, egp_200 0.70 / 0.71 (precision / recall) |
| Model size | 27 KB (pickle) |
| Speed | 0.003 ms per crop to classify on the laptop, after features |

Per-class precision and recall:

| Class | Precision | Recall | Support |
|---|---|---|---|
| egp_5 | 0.68 | 0.56 | 116 |
| egp_10 | 0.71 | 0.71 | 106 |
| egp_20 | 0.42 | 0.40 | 101 |
| egp_50 | 0.62 | 0.65 | 82 |
| egp_100 | 0.51 | 0.64 | 78 |
| egp_200 | 0.70 | 0.71 | 95 |

Read this as a floor, not as the ceiling. Colour alone does not separate Egyptian notes, which reach about 61 %.
A CNN (WS09-03) will do much better on this synthetic set, but nobody has trained one yet. A high score on
synthetic composites would still not prove phone accuracy without own photos.

## Effort left before currency could be claimed
1. **WS09-03 (Mahmoud):** train MobileNetV3 and report accuracy. About 1 week, not started.
2. **Own phone photos:** at least 20 per class, at several angles and lighting levels, with a human label check
   (the WS09-02 open item). This needs the team phone, which is still unresolved.
3. **WS09-05:** export to the phone and measure accuracy and latency on the phone.
4. **WS09-06 / WS09-07:** retrain on the frozen data, then speak the result through the engine.

That is roughly 3 weeks of work on the critical path of a phone the team does not yet have.

## Decision
**No-go for currency at Gate 2.** Gate 2 claims detection, warnings, read text, wake word and STT, not currency.
- Following the Notion cut ladder, WS09-05, WS09-06 and WS09-07 (AVN-70, AVN-71, AVN-72) are marked **cut for now**.
- WS09-03 (training) may still run, because it is cheap and keeps the option open.

**Reopen rule:** the team may reopen currency at the Gate 3 planning review only if all of these hold:
- a WS09-03 model reaches **≥ 95 % accuracy with no class below 90 % recall** on **own phone photos**, not only the synthetic set;
- it is **≤ 10 MB** on the phone;
- WS09-05..07 still fit before the Gate 3 freeze.

## Consequences
- No app code changes. `CurrencyClassifier` stays a fake, and no currency speech path is built.
- The demo script must not show currency.
- `baseline_check.py` stays as a reproducible yardstick that any future model has to beat.
- The photos stay on the team drive. Git only has the script and the numbers.
