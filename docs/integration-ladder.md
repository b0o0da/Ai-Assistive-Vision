# Integration ladder (WS-25)

Owner: Loay (WS25-01, AVN-200) | Reviewer: Mahmoud | Last verified: 2026-11-30 | Applies to: `develop`

Most failures will happen at seams, not inside modules. This document fixes **the order** in which
fakes are replaced by real components, **one seam per step**, so that a failure always has one
suspect. It follows `docs/architecture.md` section 7 ("Swap one seam at a time") and the
Integration Seams database in Notion.

## Rules

1. **One swap per build.** A build replaces exactly one fake with its real component. Two swaps in
   one PR are two PRs.
2. **Both sides review.** The producer owner and the consumer owner of a seam both review the swap PR
   (see the seam table below).
3. **The contract does not move.** A swap never changes `contracts/`. If it has to, stop: that needs a
   Technical Decision in `docs/decisions/` and a version bump (`docs/api-contract.md` section 7).
4. **Rollback is a config change.** Every real component sits behind the same interface as its fake
   and is chosen by the `REAL_SEAMS` build flag (Android) or `MOCK_MODE` / `VLM_PROVIDER` (backend).
   A failed swap is rolled back by removing the seam from `REAL_SEAMS`, never by reverting other code.
5. **Evidence or it did not happen.** A rung is done only when its exit test is merged on `develop`
   and green in CI (or, for on-phone rungs, a test report in `docs/evidence/` with the build, phone
   and date).

## The eight rungs

Rung numbers follow the WS-25 tasks on the plan board. `docs/architecture.md` section 7 lists the same
steps with "contracts validate" as its step 1; that check is now permanent CI (Contracts job) and is
a precondition of every rung below.

| Rung | Task | Gate | Seams swapped | Runs on | Exit test (evidence) | Owner |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | WS25-02 (AVN-201) | G1 | Frame source -> detector -> tracker -> engine -> speaker, **all fakes** | JVM (CI) | `Rung1CameraToSpeechTest`: a fixture sequence produces a spoken warning with side and band; duplicates suppressed | Loay |
| 2 | WS25-03 (AVN-202) | G2 | App -> backend, **mock backend** (all 9 endpoints, every `X-Mock-Scenario`) | JVM (CI), then phone against docker | `Rung2BackendSmoke`: every endpoint parses; every failure scenario gives its spoken fallback | Loay |
| 3 | WS25-04 (AVN-203) | G2 | Physical seams one at a time: real detector, then real tracker, then real camera | JVM, then phone | `Rung3PhysicalSeamTest` per seam; on-phone report with FPS and latency per seam | Mostafa S. |
| 4 | WS25-05 (AVN-256) | G2 | Wake word -> STT -> intent -> speech on fakes, then real wake word and STT | JVM, then phone | `Rung4VoiceSeamTest`; emergency phrases always route to SOS | Loay |
| 5 | WS25-09 (AVN-260) | G3 | Backend `MockProvider` -> real VLM for `/describe` and `/ask` | Backend + phone | `Rung5RealVlmSmoke` on 10 images; timeout gives fallback; consent gate fires first | Mostafa S. |
| 6 | WS25-16 (AVN-261) | G3 | Snapshot fixtures -> real AccessibilityService; image fixtures -> real capture | Phone | `Rung6ScreenSwapChecklist` with swap log; blocked screens never reach the ladder | Mostafa S. |
| 7 | WS25-10 (AVN-262) | G3 | GPX replay -> real GPS; fake SMS -> real SMS (**team phone only**) | Phone | `Rung7SwapChecklist` with swap log and a regression run after each swap | Mostafa S. |
| 8 | WS25-11 (AVN-263) | G3 | Last fakes out; faces and currency only if the G2 go/no-go said go | Phone | `docs/rung8-report.md`: list of remaining fakes (target: none) | Mostafa S. |

**Rung 3 status (1 Dec 2026):** JVM part green. `Rung3PhysicalSeamTest` passes 10/10: S2, S3 and S4 on their own, then `DetectionPipeline` with one real part swapped in at a time. FakeDetector stays.
Two known gaps are pinned in the test. A close person or chair is held as Info, below Warning (WS16-15). The `night` person is never tracked, because every box is below the tracker's `highConfidence` of 0.45. The phone part (real detector and camera, FPS and latency per seam) is still open.

The pipeline convergence tasks run alongside rungs 3 to 6: WS25-06 (physical pipeline into the
engine), WS25-07 (voice), WS25-08 (digital and notifications). WS25-12 adds the guard test that
fails if anything calls `TextToSpeech` outside the `SpeechOutput` implementation.

## Seam table

Producer owner first, consumer owner second. Both review the swap. "Switch" is how the real side is
selected.

| # | Seam (interface) | Stand-in | Real component | Switch | Owners | Rung |
| --- | --- | --- | --- | --- | --- | --- |
| S1 | Camera -> detector (`FrameSource`) | `FakeFrameSource`, `VideoFileFrameSource` (WS04-01) | `CameraXFrameSource` | `REAL_SEAMS=camera` | Loay, Mostafa O. | 1, 3 |
| S2 | Detector -> tracker (`Detector`) | `FakeDetector` + `contracts/fixtures` detection sequences | ONNX detector with postprocessing | `REAL_SEAMS=detector` | Mostafa O., Marwan | 1, 3 |
| S3 | Tracker -> engine (`Event`, `EngineInput.submit`) | Event fixtures in `contracts/fixtures/events/`, scenario timelines | `IouTracker` + `TrackEventBuilder` | `REAL_SEAMS=tracker` | Mostafa O., Marwan | 1, 3 |
| S4 | Engine -> speaker (`SpeechOutput`) | `FakeSpeaker` | Android `TextToSpeech` wrapper (WS13-02) | DI binding | Marwan, Boda | 1, 3 |
| S5 | Wake word -> voice flow (`WakeWord`) | `FakeWakeWord` (debug button) | Library chosen in TD-002 | DI binding | Boda, Boda | 4 |
| S6 | STT -> intent router (`SttEngine`, `Transcript`) | `FakeSttEngine` (typed text) | Android `SpeechRecognizer` | DI binding | Boda, Mostafa S. | 4 |
| S7 | App -> backend (9 endpoints, `ApiEnvelope`) | Mock backend (`MOCK_MODE=true`, `X-Mock-Scenario`) | Deployed backend | Settings: base URL, mock scenario | Mostafa S., Mahmoud | 2, 5 |
| S8 | Backend -> VLM (`VlmProvider`) | `MockProvider` | Primary and fallback providers | `MOCK_MODE`, `VLM_PROVIDER` | Mahmoud, Mostafa S. | 5 |
| S9 | Screen reader -> screen ladder (`ScreenSnapshot`) | Snapshot fixtures, mock messaging app | AccessibilityService | DI binding | Loay, Marwan | 6 |
| S10 | Screen capture -> screen AI | Image fixtures incl. secure and blank | Capture path from TD-004 | DI binding | Loay, Marwan | 6 |
| S11 | Notifications -> engine (`NotificationSource`) | `FakeNotificationSource` | `NotificationListenerService` | DI binding | Loay, Marwan | 6 |
| S12 | Location -> navigation (`LocationSource`) | `FakeLocationSource` (GPX replay) | Fused location | `REAL_SEAMS=location,navigation` | Mostafa O., Boda | 7 |
| S13 | SOS -> SMS (`Sos`, `SmsSender`, `SosLocationFixer`) | `FakeSos`, `FakeSmsSender`, `FakeSosLocationFixer` (WS21-01) | `SmsManager`, allow-listed team numbers only (WS21-06); `FusedLocationProvider` | `REAL_SEAMS=sms,location` | Boda, Mostafa O. | 7 |
| S14 | Backend -> database | SQLite in tests (`app/db/migrate.py`) | PostgreSQL 16 + pgvector | `DATABASE_URL` | Mahmoud, Mostafa S. | 5 |

## Swap checklist (copy into the swap PR)

```
Seam: S__ <name>            Rung: __        Task: AVN-___
[ ] Only this seam changes in this PR (one swap per build)
[ ] contracts/ untouched; validate_contracts.py and check_contract_drift.py green
[ ] Real component implements the same interface as the fake; callers unchanged
[ ] Fake still selectable (REAL_SEAMS / MOCK_MODE) and still covered by tests
[ ] Exit test for this rung green in CI (or on-phone report linked below)
[ ] Failure path checked: the real side fails soft (bounded result or spoken fallback)
[ ] No new content in logs (frames, audio, screen text, notification text)
[ ] Producer owner and consumer owner both approved
Evidence: <CI run link or docs/evidence/... file>
Rollback: remove "<seam>" from REAL_SEAMS (or set MOCK_MODE=true) and rebuild
```

## Swap log

Record every swap and every rollback here, newest first.

| Date | Seam | Rung | Direction | Build / commit | Result | By |
| --- | --- | --- | --- | --- | --- | --- |
