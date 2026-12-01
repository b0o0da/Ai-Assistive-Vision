# TD-007: Third tested app for screen reading

1 Dec 2026 · Owner: Marwan (WS17-10, AVN-96) · Status: **Decided** (review at Gate 2)
Contract impact: [x] none  [ ] yes

## Context
Screen reading (WS-17) is tested on a fixed list of apps, and their behaviour is frozen before the demo. The first
three are fixed already:
- **Mock messaging app:** fixture-based, WS17-04.
- **WhatsApp:** read-only, never send.
- **Facebook:** reading a post.

TD-007 picks the third real app. Architecture.md puts "third tested app" **last** in the cut order, so the choice
has to be cheap to support and must not add risk.

## Criteria
1. **Always on the test phone**, with no account or sign-in. A demo must not depend on a login.
2. **A good accessibility tree:** text or descriptions on the rows, few unlabelled buttons.
3. **Read-only value:** something a blind user actually asks for, with no write action needed.
4. **No personal data** on screen by default, so test captures and fixtures stay clean.
5. **Testable without the phone:** on the API 34 emulator, and as a JSON fixture in CI.
6. **Stable:** layout does not change with content or network.

## Options considered
| Option | 1 Always there | 2 Tree | 3 Value | 4 No personal data | 5 Emulator/CI | 6 Stable |
|---|---|---|---|---|---|---|
| **Android Settings** (`com.android.settings`) | ✅ system app | ✅ measured below | ✅ "is Wi-Fi on?", "how much battery?" | ✅ | ✅ emulator + `settings_list.json` fixture already in golden tests | ✅ |
| Chrome (`com.android.chrome`) | ✅ preinstalled on most phones | ⚠ depends on each web page | ✅ web reading | ⚠ pages and history can hold personal data | ⚠ needs network, and pages change | ❌ |
| Gmail (`com.google.android.gm`) | ⚠ needs a Google account | ✅ | ✅ | ❌ inbox is personal data | ⚠ needs an account | ⚠ |
| Messages (`com.google.android.apps.messaging`) | ✅ | ✅ | ✅ | ❌ SMS content | ⚠ | ✅ |

Chrome is the strongest alternative, because it opens up web reading. But a web page's tree is unbounded and
changes over time, so it fails criterion 6 and makes the frozen-demo rule impossible. Web reading can be a
**Should** item after Gate 3 if time allows.

## Evidence (API 34 emulator, 1 Dec 2026)
- Settings main screen, `uiautomator` accessibility dump: **65 nodes, all from `com.android.settings`, 16 with
  text, 10 clickable, only 1 clickable node with no label in its subtree, 2 scrollable, 0 password fields**.
- Settings `versionName` 14 (`versionCode` 34) on Android 14.
- Rows are read in a natural way: "Network & internet, Mobile, Wi-Fi, hotspot", "Battery, 100%",
  "Storage, 45% used - 8.81 GB free".
- The golden fixture `tests/fixtures/screens/settings_list.json` already covers the Settings edge cases in
  `TextNormalizerGoldenTest`: row and switch duplicates, bidi marks, and a password field that is never read.

## Decision
**Android Settings is the third tested app.** The scope is **read-only**: read the visible screen, scroll and go
back. The assistant never toggles a switch or changes a setting in the MVP. That matches the "Never performed"
list in `docs/screen-capabilities.md`.

## Consequences
- `docs/supported-apps.md` holds the matrix. `docs/screen-capabilities.md` row "Third app (TD-007)" is now Android Settings.
- WS17-12 (AVN-98, phone test) covers WhatsApp, Facebook, the mock app and Settings.
- No new code. The existing deny-list and `TextNormalizer` apply as they are.
- Chrome or web reading is out of the MVP.
