#!/usr/bin/env bash
# SHADOX AI - build the APK in the cloud (GitHub Actions) and download it to this phone.
#
#   bash build.sh
#
# What it does: installs git + GitHub CLI, signs you in to GitHub (one time), pushes this
# project to a PRIVATE repo called shadox-ai, waits for the build, downloads SHADOX_AI.apk
# and opens the installer. Nothing here needs the Android SDK on the phone.

set -u

REPO_NAME="${SHADOX_REPO:-shadox-ai}"
cd "$(dirname "$0")" || exit 1

die() { printf '\n  x %s\n\n' "$1" >&2; exit 1; }
say() { printf '  %s\n' "$1"; }

printf '\n  SHADOX AI - Cloud build\n  -----------------------\n\n'

# ---------------------------------------------------------------- tools
for tool in git gh; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    say "Installing $tool..."
    pkg install -y "$tool" >/dev/null 2>&1 || die "Could not install $tool. Run: pkg install $tool"
  fi
done

# ---------------------------------------------------------------- GitHub login
if ! gh auth status >/dev/null 2>&1; then
  say "Sign in to GitHub (free account). Follow the prompts:"
  say "choose GitHub.com > HTTPS > Yes (authenticate Git) > Login with a web browser."
  say "Copy the one-time code, open the link, paste the code, approve."
  printf '\n'
  gh auth login -h github.com -p https -w || die "GitHub sign-in did not finish."
fi
gh auth setup-git >/dev/null 2>&1

# ---------------------------------------------------------------- git identity + repo
[ -d .git ] || git init -q -b main || die "git init failed."
git config user.name  >/dev/null 2>&1 || git config user.name  "SHADOX Builder"
git config user.email >/dev/null 2>&1 || git config user.email "shadox@users.noreply.github.com"
git branch -M main >/dev/null 2>&1

git add -A
if ! git diff --cached --quiet; then
  git commit -q -m "Build SHADOX AI" || die "git commit failed."
fi

OWNER="$(gh api user -q .login 2>/dev/null)" || die "Could not read your GitHub account."

if ! git remote get-url origin >/dev/null 2>&1; then
  if gh repo view "$OWNER/$REPO_NAME" >/dev/null 2>&1; then
    git remote add origin "https://github.com/$OWNER/$REPO_NAME.git"
  else
    say "Creating private repo $OWNER/$REPO_NAME ..."
    gh repo create "$REPO_NAME" --private --source=. --remote=origin >/dev/null \
      || die "Could not create the GitHub repo."
  fi
fi

say "Uploading the project..."
git push -u origin main --force-with-lease >/dev/null 2>&1 || git push -u origin main >/dev/null 2>&1 \
  || die "git push failed. Run: gh auth login   then try again."

# ---------------------------------------------------------------- wait for the build
say "Starting the build on GitHub (takes about 4-8 minutes)..."
SHA="$(git rev-parse HEAD)"
RUN=""
pick_run() {
  gh run list --workflow build.yml --limit 20 --json databaseId,headSha \
    -q ".[] | select(.headSha==\"$SHA\") | .databaseId" 2>/dev/null | head -n 1
}
# Only accept the run for THIS upload, never an older finished run (that would download an old APK).
for _ in $(seq 1 15); do
  sleep 3
  RUN="$(pick_run)"
  [ -n "$RUN" ] && break
done
if [ -z "$RUN" ]; then
  gh workflow run build.yml --ref main >/dev/null 2>&1
  for _ in $(seq 1 15); do
    sleep 3
    RUN="$(pick_run)"
    [ -n "$RUN" ] && break
  done
fi
[ -n "$RUN" ] || die "The build did not start. Open github.com/$OWNER/$REPO_NAME/actions to see why."

gh run watch "$RUN" --exit-status >/dev/null 2>&1
STATUS=$?
if [ "$STATUS" -ne 0 ]; then
  printf '\n'
  say "The build failed. The error lines from the log:"
  gh run view "$RUN" --log-failed 2>&1 \
    | grep -E "e: file|error:|Unresolved|Could not" \
    | sed -E 's/^build[[:space:]]+UNKNOWN STEP[[:space:]]+[0-9TZ:.-]+[[:space:]]//; s#file:///home/runner/work/[^/]+/[^/]+/##' \
    | cut -c1-230 | head -n 20
  die "Build failed. Open github.com/$OWNER/$REPO_NAME/actions/runs/$RUN for the full log."
fi

# ---------------------------------------------------------------- download
OUTDIR="$(pwd)/dist"
rm -rf "$OUTDIR"; mkdir -p "$OUTDIR"
gh run download "$RUN" -n SHADOX_AI -D "$OUTDIR" >/dev/null 2>&1 || die "Could not download the APK."
APK="$OUTDIR/SHADOX_AI.apk"
[ -s "$APK" ] || die "The build finished but no APK was found."

DEST="$APK"
if [ -d "$HOME/storage/downloads" ]; then
  cp -f "$APK" "$HOME/storage/downloads/SHADOX_AI.apk" && DEST="$HOME/storage/downloads/SHADOX_AI.apk"
else
  say "(Tip: run termux-setup-storage once to also get a copy in your Downloads folder.)"
fi

printf '\n'
say "APK ready: $DEST"
say "Opening the installer. If Android asks, allow Termux to install apps."
printf '\n'
if command -v termux-open >/dev/null 2>&1; then
  termux-open "$APK" 2>/dev/null || say "Open the file manually: Files > Download > SHADOX_AI.apk"
else
  say "Open it manually: Files > Download > SHADOX_AI.apk"
fi
NUM="$(gh run view "$RUN" --json number -q .number 2>/dev/null)"
if [ -n "$NUM" ]; then
  say "This is build 1.0.$NUM. When SHADOX opens it shows 'build 1.0.$NUM' under the orb for a few"
  say "seconds. If you see a different number, the OLD app is still installed - uninstall it, install again."
fi
say "After installing, run:  bash setup.sh"
printf '\n'
