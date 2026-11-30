# TD-002: Wake-word library (WS11-02, AVN-80)

1 Dec 2026 · Owner: Boda · Status: **Decided: openWakeWord** (desk research; on-phone numbers to follow in WS11-07 / WS11-08)
Contract impact: [x] none  [ ] yes

## Context

WS-11 needs an always-on, on-device wake word that feeds the voice flow, plus a separate emergency
keyword spotter for the SOS fast path. Both must work **offline** (architecture.md WS-11: "must run
offline and cheaply"; the SOS path never depends on the network). The app already ships ONNX
Runtime for Android (`onnxruntime-android` 1.31.1, used by the detector), and the `WakeWord`
interface in `voice/Voice.kt` is already used by the voice flow with `FakeWakeWord` behind it.

The plan compared two options: openWakeWord and Porcupine (custom keyword).

## Options considered

| | A. openWakeWord | B. Porcupine (Picovoice) |
| --- | --- | --- |
| Licence of the engine | Apache-2.0 (library and the Android Kotlin ports) | Proprietary SDK, used under Picovoice's terms and plan limits |
| Runs without network | Yes, fully on device | Audio is processed on device, but the SDK needs a valid AccessKey: it is validated when the engine starts and is used to enforce plan limits, so the engine does not start without it |
| Cost and access for this project | Free | Picovoice reported discontinuing its old Free Tier, with Free Tier AccessKeys disabled after 30 Jun 2026 (community reports of the vendor email); current paid plans are aimed at commercial deployments. A key for a field test and a public demo is not guaranteed |
| Custom wake phrase | Train our own model (synthetic TTS positives + negatives), export to ONNX or TFLite | Trained in the Picovoice Console, one model file per platform |
| Fit with our stack | ONNX models on the ONNX Runtime we already ship; mel-spectrogram + embedding models + a small classifier per phrase | Separate native library, `.ppn` keyword files, AccessKey kept as a secret |
| Pretrained models | The official pretrained wake-word models are CC BY-NC-SA 4.0: fine for this research prototype, but we train and ship **our own** phrase model so the shipped model's terms are our own | Built-in keywords only for its own phrases |
| Risk | Accuracy depends on our training data; false triggers must be measured | Vendor access and terms can change under us (as above); an offline SOS path must never depend on a licence check |

## Decision

**A: openWakeWord**, run with the ONNX Runtime the app already ships, behind the existing `WakeWord`
interface (`RealWakeWord`, WS11-05). The emergency keyword spotter (`EmergencyKeywordDetector`) uses
the same engine with its own small phrase model. `FakeWakeWord` stays selectable through `REAL_SEAMS`.

Porcupine is not used: an engine that needs a validated access key cannot be the entry point of an
assistive app whose emergency path must work with no network, and access to the vendor's free use
for this project is no longer assured.

## Consequences

- **WS11-05 (AVN-83)**: implement `RealWakeWord` on openWakeWord ONNX models; sensitivity in config;
  pause detection while `SpeechOutput` speaks (WS11-06).
- **Models**: train our own wake phrase and the emergency phrases; add them to `models/manifest.json`
  with SHA-256, licence and source, fetched by `scripts/fetch_models.py`, never committed. Record the
  training data and its licence in `datasets/LICENSES.md`. Do not ship the CC BY-NC-SA pretrained models.
- **Evidence still owed** (the WS11-02 acceptance asked for measured numbers; Porcupine could not be
  measured without a valid key): false triggers per hour, miss rate and latency on the recorded
  street-noise and command clips (WS11-07, WS24-11) and the 30-minute street test (WS11-08). Battery
  cost per hour goes to WS-27. Add those numbers to this file when they exist.
- **Contract**: none. **Licence**: Apache-2.0, compatible with the project's AGPL release (TD-001).

## References

- openWakeWord (Apache-2.0) and its official pretrained models (CC BY-NC-SA 4.0, Hugging Face `davidscripka/openwakeword`)
- Open-source Android ports on ONNX Runtime, e.g. `openwakeword-android-kt` (Apache-2.0)
- Picovoice Porcupine docs (AccessKey required at initialisation) and pricing / FAQ pages
- Home Assistant community, "Picovoice confirmed Free Tier AccessKeys will stop working after June 30, 2026"
