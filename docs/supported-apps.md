# Supported apps for screen reading (WS17-10)

Scope is **read-only** for every app. The assistant reads what is on screen and can scroll and go back. It
**never** sends, deletes, buys, pays, posts, confirms or toggles anything in the MVP (android/CLAUDE.md). The
third app was chosen in `docs/decisions/TD-007-third-tested-app.md`.

Versions are frozen on the team phone before the demo, with auto-update off. **Phone versions are still to be
recorded:** the team has no test phone yet. The emulator column is what was checked on 1 Dec 2026.

| App | Package | Version (emulator, 1 Dec) | Version (team phone) | Read | Scroll | Back | Open | Summary (`/screen/summarize`) | Fixture | Known issues |
|---|---|---|---|---|---|---|---|---|---|---|
| Mock messaging app | (fixtures only) | n/a | n/a | ✅ fixtures | planned (WS17-08) | planned (WS17-08) | n/a | ✅ mock backend | `mock_messaging_thread.json` | Fixture-based, no real app |
| WhatsApp | `com.whatsapp` | not installed | to record | ✅ fixtures (chat list, thread) | planned (WS17-08) | planned (WS17-08) | planned (WS17-08) | ✅ mock backend | `whatsapp_chat_list.json`, `whatsapp_chat_thread.json` | Icon buttons without labels are dropped; read ticks kept; reply/send never performed |
| Facebook | `com.facebook.katana` | not installed | to record | ✅ fixture (feed post) | planned (WS17-08) | planned (WS17-08) | planned (WS17-08) | ✅ mock backend | `facebook_feed_post.json` | Feed changes with content; Reels/video only one frame plus caption (WS-18, Should) |
| **Android Settings** (TD-007) | `com.android.settings` | 14 (versionCode 34), Android 14 | to record | ✅ fixture + live emulator tree (65 nodes, 1 unlabelled clickable) | planned (WS17-08) | planned (WS17-08) | planned (WS17-08) | ✅ mock backend | `settings_list.json` | Switches are read, never toggled; vendor skins (Samsung, Xiaomi) change row text |

**Status words:**
- ✅ works today in code and tests.
- "planned (WS17-08)": the read/scroll/back/open actions are AVN-94 (Loay, Backlog).
- "to record": fill in on the team phone during WS17-12 (AVN-98).

**Always blocked:** password fields, `FLAG_SECURE` windows and deny-listed packages (banking, wallets).
`banking_blocked.json` checks that nothing is read from them.

**How to add an app:** add a golden fixture in `tests/fixtures/screens/`, then a row here and in
`docs/screen-capabilities.md`. Test it on the team phone with its version frozen.
