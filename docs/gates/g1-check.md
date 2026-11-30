# Gate 1 exit check (AVN-295, WS25-17)

Owner: Mostafa S. · Reviewer: Mahmoud

**Gate 1 claim** (docs/architecture.md, "Phase gates"): *contracts frozen, camera to speech works.*
Planned for the end of week 2.

| Run | Date | Checked on | Verdict |
| --- | --- | --- | --- |
| 1 | 27 Oct 2026 (week 3) | `develop` | NO-GO |
| 2 | 22 Nov 2026 (week 7) | `develop` @ `7e70baf` (PR #44) | NO-GO: contracts PASS, camera to speech not demonstrated |
| **3** | **1 Dec 2026 (week 8)** | **`develop` @ `40dea5a` (PR #89)** | **GO** |

## Verdict (run 3): GO

Both halves of the claim hold on `develop`. Contracts are frozen at 1.3.0 and checked on every PR.
Camera to speech is demonstrated end to end on fakes by the Rung 1 test, through the real pipeline
and the assembled engine. One process item is left to the repo owner and does not block the claim
(section 3).

## 1. Contracts frozen: PASS

| Check | Result | Evidence |
| --- | --- | --- |
| Contract version and status | PASS | `docs/api-contract.md`: Version **1.3.0**, FROZEN; change rule in section 7; versions 1.1.0 to 1.3.0 each have a TD (TD-008, TD-010, TD-005, TD-011) |
| Freeze lock | PASS | `contracts/contract.lock.json` version 1.3.0; `python scripts/check_contract_drift.py`: lock ok, frozen contract files unchanged |
| Fixtures valid, negatives rejected | PASS | `python scripts/validate_contracts.py`: 102 fixtures checked (8 must-reject), 0 failures (includes the 7 screen snapshots, AVN-26) |
| Kotlin and Pydantic match schemas | PASS | `check_contract_drift.py`: 57 comparisons, 0 drift |
| Backend matches fixtures | PASS | `cd backend && ruff check . && pytest -q`: all checks passed, 263 passed |
| Kotlin parses every fixture | PASS | `android/contracts` `FixtureTest` in the CI "Android" job (contracts 36 tests, 0 failures) |
| Enforced in CI | PASS | CI "Contracts" job runs validation, drift and lock on every PR into `develop` and `main` |

## 2. Camera to speech: PASS (on fakes, as the claim allows)

| Link in the chain | On develop | Where |
| --- | --- | --- |
| Frame source | Yes | `VideoFileFrameSource` (AVN-14, PR #78), `CameraXFrameSource`, `FakeFrameSource` |
| Detector | Yes | `FakeDetector` replaying labeled sequences; real ONNX detector wired to camera frames (AVN-10, PR #73) |
| Postprocess, tracker, side, band, events | Yes | `DetectionPostprocessor` (#63), `IouTracker` (#64), `BoxSmoother` (#65), `TrackEventBuilder`, `SideEstimator`, `DistanceBander` |
| Assembled engine | Yes | engine v1 (AVN-52, PR #61) wired into the app as `AppPriorityEngine` (PR #69) |
| Speaker | Yes (fake) | `FakeSpeaker` (AVN-161, PR #26). Real Android TTS is WS13-02, Gate 2 |
| **Rung 1 test** | **Yes** | `Rung1CameraToSpeechTest` (AVN-201, PR #80) |

What Rung 1 proves (`android/app/src/test/kotlin/avn/app/integration/Rung1CameraToSpeechTest.kt`):
`VideoFileFrameSource` -> `FakeDetector` (`car_from_right`) -> `IouTracker` -> `TrackEventBuilder` ->
`AppPriorityEngine` -> `FakeSpeaker`, through the real `DetectionPipeline`:

- a **Warning** is spoken at medium / right ("Vehicle approaching on your right"), then a **Critical**
  at near / right ("..., close"): side and band, never metres;
- replaying the same clip 2 s later speaks nothing new; every repeat is suppressed as COOLDOWN or DUPLICATE;
- every spoken line matches an engine decision, and nothing in `:app` calls `.speak(` outside the engine.

Run locally before merge: `./gradlew ktlintCheck assembleDebug check` green (app 307 / engine 84 /
contracts 36 tests on the last PR, 0 failures); the CI "Android" job runs the same on every PR.

**Known limit, carried to Gate 2:** with the current risk formula a close person (about 42) or chair
(about 38) stays below the Warning threshold (45), so only vehicles reach Warning and Critical
(WS16-15). Nothing has run on a physical phone yet.

## 3. Process items

| Item | Status |
| --- | --- |
| `docs/branching.md`, CODEOWNERS, PR template, PR title and branch checks | PASS |
| CI on every PR (WS01-02) | PASS: Contracts, Secret scan, Backend, Android, PR title, branch name; debug APK uploaded on every `develop` build (AVN-28, PR #84) |
| Integration ladder doc (WS25-01) | PASS: `docs/integration-ladder.md` (AVN-200, PR #77) |
| Decision records due at G1 | PASS: TD-001, TD-002 (PR #87), TD-004 (desk research, device test pending), TD-005, TD-006, TD-008 to TD-011 in `docs/decisions/` |
| Interfaces and fakes for every seam (WS03-02) | PASS: one injected `RealSeams` set; `AllFakesGraphTest` boots the app with every seam fake (AVN-104, PR #79) |
| Branch protection on `main` and `develop` (WS01-01) | **Owner action, not blocking.** Collaborators get HTTP 404 from the protection API, so it can only be confirmed by the repo owner: Settings -> Branches, or `./scripts/setup_branch_protection.sh b0o0da/Ai-Assistive-Vision` (the script's default repo name is the old one). Enabling it requires one approving review and green checks before any merge |

G1-tagged tasks still open that are **not** part of the exit claim: WS07-02 (own OCR photos, needs a
camera), WS18-01 (TD-004 device test, needs a phone).

## 4. Close-out

1. Merge this check into `develop`.
2. Open a PR `develop` -> `main` titled "Gate 1: contracts frozen, camera to speech works"; merge it
   with a merge commit once the checks are green.
3. On the merge commit on `main`: tag `contract-v1.3.0` (and `contract-v1`, the name in
   `docs/api-contract.md`) and `g1`, then push the tags.

## How to re-run

```
python scripts/validate_contracts.py
python scripts/check_contract_drift.py
cd backend && ruff check . && pytest -q
cd android && ./gradlew ktlintCheck assembleDebug check     # includes Rung1CameraToSpeechTest
```
