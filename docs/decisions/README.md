# Technical decisions

Each decision is also a row in the Notion "Technical Decisions" database. Record the outcome here when it is made: context, options, decision, consequences.

| ID | Question | Options | Due | Status |
| --- | --- | --- | --- | --- |
| TD-001 | Detector licence | YOLO nano (AGPL: accept and release compatibly) vs an Apache-licensed detector | Before week 3 | Resolved: AGPL accepted; source is public + weights SHA-256-fetched, not committed; see NOTICE.md |
| TD-002 | Wake word library | openWakeWord vs Porcupine custom keyword | Before week 3 | Decided: openWakeWord on the app's ONNX Runtime (Porcupine needs a validated AccessKey and its free use is no longer assured); on-phone false-trigger numbers to follow; see `TD-002-wake-word-library.md` |
| TD-004 | Screenshot method | MediaProjection (per-session consent) vs AccessibilityService.takeScreenshot | Week 3 | Open: desk research in `TD-004-screenshot-path.md`, proposes takeScreenshot; device test pending |
| TD-005 | Backend authentication | Per-install `X-API-Key` vs other schemes | Gate 1 | Decided: per-install key, 401/429 rules (contract 1.2.1); see `TD-005-backend-auth.md` |
| TD-006 | Text destinations in `/route` (WS20-03) | Backend resolves text (e.g. "nearest pharmacy") inside the Maps proxy vs coordinates only | Gate 1 | Decided: backend resolves text server-side, `destination` stays a free string; see `TD-006-text-destinations.md` |
| TD-007 | Third tested app for screen reading | Android Settings vs Chrome vs Gmail vs Messages | Week 3 | Decided: Android Settings, read-only (Chrome fails stability; Gmail/Messages show personal data); see `TD-007-third-tested-app.md` |
| TD-008 | Transcript schema and ActionPlan field names (AVN-35) | add Transcript schema (minor 1.1.0) / rename ActionPlan to Notion names (major 2.0.0) | Week 2 | Proposed, see `TD-008-transcript-schema.md` |
| TD-009 | OCR interaction | Continuous OCR vs capture then read on request | — | Decided: on-demand capture/read flow; see `TD-009-on-demand-ocr-workflow.md` |
| TD-010 | Failure-case fixtures (AVN-37) | 19 failure fixtures + 4 new mock `X-Mock-Scenario` values vs none | Week 2 | Decided: see `TD-010-failure-fixtures.md` |
| TD-011 | Transcript `is_final` flag (AVN-88) | optional `is_final` (additive, minor 1.3.0) vs required field (major) vs no flag | Week 2 | Decided: optional `is_final`, absent means true; see `TD-011-transcript-is-final.md` |

Template for a decision file `TD-xxx-short-name.md`:

```
# TD-xxx: <question>
Date · Owner · Status: Decided
Contract impact: [ ] none  [ ] yes, contract version X.Y.Z → X.Y.Z (see docs/api-contract.md §7)
## Context
## Options considered
## Decision
## Consequences (code, contract, licence, schedule)
```
