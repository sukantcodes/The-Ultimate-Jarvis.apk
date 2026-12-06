# JARVIS self-improvement

JARVIS can notice problems in itself, talk them through with the owner, and then write, test, build and publish the fix. It is built so that **a wrong answer from a weak free model can never reach your phone**: the model proposes, a set of locks it cannot touch decides.

## Two ways to start it (neither needs the app open)

**From any terminal, or the GitHub mobile app** (repository owner only):

```bash
scripts/jarvis-improve.sh "The weather card shows Celsius when the phone is set to Fahrenheit"
# or without the helper:
gh workflow run self-improve.yml --ref Antigravity -f task="Describe what to fix or add"
```

From there it runs by itself, start to finish, in GitHub Actions: it picks the files, writes the code, checks it, reviews it, builds and tests it exactly like your real build, opens the pull request, (after the trust ramp) merges, starts your real build, **watches it**, and if that fails it undoes the merge and repairs only what failed.

**From the JARVIS app**: JARVIS notices a problem, discusses it with you, and after you approve with your owner password the same pipeline runs.

Only `sukantxplodeprime@gmail.com` can see or use the app side. Guests and other accounts never see it. Guest mode and every other account have no tools, no menu row and no mention of it in the assistant's prompt, and the server answers them with the same `404` as a page that does not exist.

## How a change travels

```
JARVIS notices a problem          (private note on the phone)
        |
JARVIS tells you and discusses it (chat; nothing is created without your agreement)
        |
self_improve_propose              (a DRAFT is saved on Supabase; asks you to confirm the tool call)
        |
Settings > Owner > Self-improvement > enter owner password > Approve      <- the human gate
        |
Supabase starts the GitHub workflow "Self-improve JARVIS" (once, only from Antigravity)
        |
  attempt (up to 3, each from a fresh start):
    locate  the model picks the files (if it can not, a plain keyword search does)
    step 1  the model writes the app code        -> checked in memory before anything is written
    step 2  the model writes the unit test, shown the code that was really written -> checked the same way
    review  a second, independent model call scores the diff (needs >= 8/10 and zero blocking issues)
    verify  fresh checkout, NO secrets, NO cache: unit tests + debug build + minified release build (R8),
            exactly the commands your real build runs
        |
publish  re-checks the rules from scratch, pushes jarvis-auto/<id>, opens a pull request
        |
first 3 improvements: you merge the pull request yourself (trust ramp)
after that:           merges itself -> builds -> signs -> your existing OTA pipeline -> update on your phone
        |
if your real build fails: it is reverted, the failure log is read, ONE small targeted repair is written and
                          checked from scratch, then the same steps run again; if that also fails, Antigravity is left as it was
```

Nothing in this flow can install silently. Android always shows its own **Install** prompt for the update, exactly as for your normal OTA updates.

## One-time setup (things only you can do)

1. **Merge the pull request that added this**, after its checks are green.
2. **GitHub, Settings > Actions > General > Workflow permissions**: tick **Allow GitHub Actions to create and approve pull requests**. Without it the pipeline can write code but cannot open the pull request.
3. **GitHub secret** `LLM_API_KEY`: the key for your model provider. **Variables** (not secrets): `JARVIS_LLM_BASE_URL` (OpenAI-compatible address, for example `https://api.deepseek.com`), `JARVIS_LLM_MODEL` (the exact model id your provider lists; give several separated by commas to enable the fallback chain) and optionally `JARVIS_LLM_REVIEW_MODEL` (a different model makes a better reviewer).
4. **Supabase secret** `SELF_IMPROVE_GITHUB_TOKEN`: a *fine-grained* personal access token limited to this one repository with only **Actions: read and write**. Do not reuse a broad token. Until it exists, approving fails safely with "not fully set up".
5. **Recommended**: in the branch protection of `Antigravity`, make **Self-improve PR guard / Rules check** and **Self-improve checks** required.
6. **Revoke any token you ever pasted into a chat** and create new ones.

## The rules

All rules live in [`.jarvis/rules.yml`](../.jarvis/rules.yml): which folders may change, size limits, banned code patterns, attempts, the trust ramp and the merge mode. Edit it by hand in a normal commit. It is read by code under `scripts/self_improve/`, and **both are permanently locked**: the guard rejects any automatic change to `.github/`, `.jarvis/`, `scripts/`, `supabase/`, Gradle files, the manifest, signing keys, login/security, permissions, purchase and ride confirmation, the update system, and the self-improvement feature itself. Entries you add to `deny` can only make it stricter.

Some limits are stored in the database, in the single row of `self_improve_settings`, and can be changed with plain SQL: improvements per day (default 2), open drafts, drafts per day, the pause threshold (3 failures in a row), and how long a silent run waits before it is stopped (90 minutes).

## Built for the weakest model

The system assumes the model will make mistakes and catches them with programs, not trust:

- **Many output formats are understood.** SEARCH/REPLACE blocks, whole-file blocks, numbered line edits, JSON with single quotes or trailing commas, markdown around headers, thinking text. Wrong indentation in a SEARCH is forgiven and re-indented. Ambiguity (a match in two places) or a match nowhere is never guessed.
- **A simpler fallback.** If a model keeps slipping on the format, the files are shown with line numbers and it only has to say "replace lines 12-13 with this".
- **One easy job at a time.** The app code is written first; the test is written second, looking at the code that was really written.
- **Model chain.** Set the `JARVIS_LLM_MODEL` variable to several models separated by commas (best first). If the first can not do the job or is unreachable, the next one gets the whole job.
- **No model needed to pick files.** If the model can not choose files, a keyword search over file names and contents does.
- **Everything is checked before a file is written**: brackets and strings balance; every import exists in the project or a library the project already uses; every class used is imported or exists; no invented classes; the `package` line matches the folder; a new class name is not already taken; test files really contain tests; plus every rule in `.jarvis/rules.yml`. Each problem is sent back to the model in plain words so it can fix exactly that. These checks were run against all 816 existing project files with zero false alarms, and against deliberate sabotage (they catch every made-up import and 99% of invented classes).

## Fixing only what failed

When a build or test fails, the model is **not** asked to write the change again. It gets the exact errors and only the code around them. It may only edit the files named in the errors (plus new test files), only a few lines (`max_repair_lines`), and the result is checked from scratch again, including all the checks above, against the whole change, so a repair cannot quietly break something else.

## Layers of protection

| Layer | What it stops |
|---|---|
| Owner-only on the server | Anyone else, including a tampered app. Confirmed email must match; optional `OWNER_USER_IDS` pins the account id. |
| Password-gated approval | The model, a tool call or the "auto-approve all" setting approving anything. |
| Strict edit format | A model "rewriting" files: every edit must match existing text exactly once. |
| Guard (in the writing job and again before publishing) | Touching protected areas, too many files or lines, deleting files or tests, secrets, shell commands, `!!`, empty `catch`, `TODO`, new web hosts. |
| Independent review | Subtle problems the rules cannot see; fails closed if it cannot be read. |
| Secretless verify job | Model-written code reading keys, writing to the repo, or poisoning a build cache. |
| Trust ramp | The first 3 improvements always wait for you. |
| Auto-revert | A merged change that fails to build is undone. |
| Pause after 3 failures, daily cap, run timeout | Runaway loops and runaway cost. |

## Honest limits

- No system can guarantee a model never writes a bug. The design guarantees a bug cannot *reach your phone unnoticed*: it must compile, pass every existing and new test, pass review, and (for the first three) pass your own reading.
- Files larger than 60 KB are never edited automatically, and the largest core files are off limits. Big refactors are a human job.
- The model only sees a handful of files per change, so it fixes focused problems, not architecture.
- Tests prove what they test. Read the first few pull requests carefully.

## Turning it off

- **Instantly**: delete the `SELF_IMPROVE_GITHUB_TOKEN` secret in Supabase. Approving then fails and nothing starts.
- **Stop a run**: cancel it in the GitHub Actions tab at any time. Nothing is merged until the final job, and a cancelled run is reported as failed and cleaned up by the timeout.
- **Remove completely**: delete the four `self-improve*.yml` workflows and the `self-improve` Supabase function.

## Testing it yourself

```bash
pip install pyyaml
python -m unittest discover -s scripts/self_improve/tests -t .
node --experimental-strip-types --test supabase/functions/self-improve/handler.test.ts supabase/functions/self-improve/oidc.test.ts
```
