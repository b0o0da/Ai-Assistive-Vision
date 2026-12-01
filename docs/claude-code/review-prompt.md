# Review prompt (any AVN pull request)

For the reviewer named on the plan board. Open Claude (Claude Code in the repo folder is best, so it
can run the tests), paste everything below the line, and replace `<PR number>`.

Claude prepares the review; **you** press Approve or Request changes on GitHub with your own account.
The *Board reviewer approved* check only counts your review, on the PR's latest commit.

---

Review pull request #<PR number> of `AVNProject/Ai-Assistive-Vision` for me. I am the reviewer the
plan board names for its task. Answer in the language I write to you in. Do not approve, merge,
push, comment on GitHub or change the board unless I ask; prepare the review and tell me.

## 0. Get the facts first

1. Read `CLAUDE.md`, and `android/CLAUDE.md` and/or `backend/CLAUDE.md` for the folders the PR
   touches, plus the "As built on develop" section of `docs/architecture.md`.
2. The PR: `gh pr view <n> -R AVNProject/Ai-Assistive-Vision --json title,body,author,headRefName,baseRefName,files,commits,reviews,statusCheckRollup`
   and `gh pr diff <n> -R AVNProject/Ai-Assistive-Vision`. Check it out in a separate worktree so my own
   work is untouched: `git fetch origin pull/<n>/head:review-<n>` then
   `git worktree add ../avn-review-<n> review-<n>`.
3. The task: the PR title starts with `AVN-<id>`. Find that task on the AVN Plan Board
   (https://claude.ai/artifact/SMMyyNjT1atVjbYHfu4f9f; tasks are keyed `WS<nn>-<nn>`). If you
   can read the board, take the task's goal, steps, "Done when" (accept), expected output, notes
   and dependencies. If you cannot, stop and ask me to paste the task card. **Never guess the task
   from the PR itself**: the point is to compare the two.

## 1. Check A: does the PR do what the task says?

For every step, every "Done when" item and every expected output file, say **Done**, **Partly**
or **Missing**, with the evidence (file and line, or the test that proves it). Then:

- Anything in the PR the task did not ask for (scope creep), and whether it belongs in another task.
- Does the PR description claim anything the code or the tests do not show?
- Dependencies: is any task this one depends on still open, and does the PR work around it?
- Is it honest about what is still faked, untested on a phone, or left for later?

## 2. Check B: does it fit the rest of the repo?

Search the repo, not just the diff, and check:

- **Hard rules** (CLAUDE.md files): contracts frozen at 1.3.0 (any change under `contracts/` needs
  a TD and the lock); only the priority engine speaks (nothing calls TTS or `SpeechOutput`
  directly); hazards are near/medium/far, never metres, speed or time-to-collision; AI output never
  raises a safety alert; no frames, audio, screen text, notification text, phone numbers or
  embeddings in logs or the database; faces are opt-in embeddings only; SOS goes to team numbers
  only; real/fake chosen through `RealSeams` (never `BuildConfig.REAL_SEAMS.split`); interface and
  fake before the real implementation; fail soft with a spoken fallback.
- **Design fit**: right module and layer (backend: router -> service -> provider; Android: `:contracts`
  and `:engine` stay pure Kotlin); same patterns and names as the code around it; no copy of
  something that already exists (search for similar classes, configs and helpers); numbers in
  config files, not hard-coded; no new dependency outside the version catalog / `pyproject.toml`.
- **Seams**: who else calls or consumes what changed (grep the callers). Will another open PR or
  task break? Is `docs/integration-ladder.md` or `docs/architecture.md` now out of date?
- **Tests**: do they test the behaviour the task asks for, including failure paths, or only the
  happy path? Run them for real in the worktree and report the actual output:
  - backend: `cd backend && ruff check . && pytest -q`
  - contracts and scripts: `python scripts/validate_contracts.py && python scripts/check_contract_drift.py && python -m pytest scripts/tests -q`
  - Android: `cd android && ./gradlew assembleDebug check` (Windows: `.\gradlew.bat`). If it cannot
    run on this machine, say so; do not claim it passed.
- **PR hygiene**: title `AVN-<id>: ...`; branch `feature|fix/<area>-<name>`; the
  `**Reviewer:** @...` line names me; the template is filled with real test numbers; no secrets,
  model weights, datasets, recordings or personal data; no AI attribution (no `Co-Authored-By`,
  no "Generated with"); commits by a team member; CI status.

## 3. What to give me

1. **Verdict**: Approve, or Request changes.
2. **Task table** from check A.
3. **Blocking issues** (must change before merge), each with file:line, why, and the fix.
4. **Non-blocking** suggestions, kept short.
5. **Test results** you actually ran, with numbers.
6. **A ready-to-paste review comment** for GitHub, in English, short and specific.
7. Anything the board should record (a new gap, a follow-up task), worded as a one-line note.

Finally remove the worktree: `git worktree remove ../avn-review-<n> --force`.
