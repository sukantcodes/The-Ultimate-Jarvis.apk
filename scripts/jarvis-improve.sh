#!/usr/bin/env bash
# Start a JARVIS self-improvement from any terminal. No app, no chat window.
#
#   scripts/jarvis-improve.sh "The weather card shows Celsius when the phone is set to Fahrenheit"
#
# It starts the workflow on GitHub, which then does everything by itself: finds the files, writes the code, checks it,
# reviews it, builds and tests it like the real build, opens a pull request (and after the trust ramp merges, builds and
# publishes), watches the real build and repairs only what fails. This script only starts it and follows the progress.
#
# One-time setup: install the GitHub CLI (gh) and run `gh auth login` as the repository owner.
set -euo pipefail

repo="${JARVIS_REPO:-sukantcodes/The-Ultimate-Jarvis.apk}"
task="${1:-}"

if ! command -v gh >/dev/null 2>&1; then
  echo "Install the GitHub CLI (https://cli.github.com) and run 'gh auth login' first." >&2
  exit 1
fi
if [ "${#task}" -lt 20 ]; then
  echo "Describe the task in at least 20 characters: what is wrong or what to add." >&2
  exit 1
fi

started="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
gh workflow run self-improve.yml --repo "$repo" --ref Antigravity -f task="$task"
echo "Started. Waiting for the run to appear..."

run_id=""
for _ in $(seq 1 20); do
  run_id="$(gh run list --repo "$repo" --workflow self-improve.yml --event workflow_dispatch --limit 5 \
    --json databaseId,createdAt --jq "[.[] | select(.createdAt >= \"$started\")] | sort_by(.createdAt) | .[0].databaseId // empty")"
  [ -n "$run_id" ] && break
  sleep 5
done
if [ -z "$run_id" ]; then
  echo "The run did not appear yet. Check: https://github.com/$repo/actions" >&2
  exit 1
fi

echo "Following run $run_id: https://github.com/$repo/actions/runs/$run_id"
gh run watch "$run_id" --repo "$repo" --exit-status
