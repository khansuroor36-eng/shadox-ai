#!/usr/bin/env bash
# SHADOX AI - Gemini key setup (run this in Termux, after the APK is installed).
#
#   bash setup.sh            first-time setup (reuses the saved key if there is one)
#   bash setup.sh --change   enter a different key
#
# The key is typed hidden, checked against Google, saved in a private file (mode 600) and
# handed to the SHADOX AI app, which stores it encrypted in the Android Keystore.
# The key is never printed, never logged and never inside the APK.

set +x
set -u

PKG_NAME="com.shadox.ai"
DIR="${SHADOX_HOME:-$HOME/.shadox}"
KEYFILE="$DIR/gemini_key"
CHECK_URL="https://generativelanguage.googleapis.com/v1beta/models?pageSize=1"

CHANGE=0
[ "${1:-}" = "--change" ] && CHANGE=1

die() { printf '\n  x %s\n\n' "$1" >&2; exit 1; }
say() { printf '  %s\n' "$1"; }

TMP="$(mktemp 2>/dev/null || echo "$HOME/.shadox_tmp.$$")"
trap 'rm -f "$TMP"; unset KEY' EXIT

printf '\n'
if [ "$CHANGE" = 1 ]; then
  printf '  SHADOX AI - Change API Key\n'
else
  printf '  SHADOX AI - First Time Setup\n'
fi
printf '  ---------------------------\n\n'

# ---------------------------------------------------------------- tools
if ! command -v curl >/dev/null 2>&1; then
  say "Installing curl..."
  pkg install -y curl >/dev/null 2>&1 || die "Could not install curl. Run: pkg install curl"
fi
command -v am >/dev/null 2>&1 || die "The 'am' command is missing. This script must run inside Termux on the phone."

KEY=""

# ---------------------------------------------------------------- get the key
if [ "$CHANGE" = 0 ] && [ -s "$KEYFILE" ]; then
  KEY="$(tr -d '\r\n ' < "$KEYFILE")"
  say "A saved key was found. Sending it to the app again."
  say "(To use a different key run: bash setup.sh --change)"
else
  say "Get a free key at: https://aistudio.google.com/apikey"
  printf '\n'
  printf '  Enter your Google Gemini API Key: '
  IFS= read -r -s KEY
  printf '\n'
  KEY="$(printf '%s' "$KEY" | tr -d '[:space:]')"

  [ -n "$KEY" ] || die "No key entered."
  case "$KEY" in
    sk-ant-*|gsk_*|sk-*) die "That looks like a key for a different service. A Gemini key comes from aistudio.google.com/apikey." ;;
  esac
  printf '%s' "$KEY" | grep -Eq '^[A-Za-z0-9_.-]{20,200}$' || die "That does not look like a Gemini API key."

  # ---------------------------------------------------------------- validate
  say "Checking the key with Google..."
  # The key goes to curl through stdin, so it never appears in a process list.
  CODE="$(printf 'header = "x-goog-api-key: %s"\n' "$KEY" \
    | curl -sS -o "$TMP" -w '%{http_code}' --max-time 20 -K - "$CHECK_URL" 2>/dev/null)" || CODE="000"

  case "$CODE" in
    200) say "Key accepted." ;;
    429) say "Key accepted (Google reports the quota is busy right now)." ;;
    400|401|403) die "Google rejected this key. Create a new one at aistudio.google.com/apikey and run this again." ;;
    000) die "Could not reach Google. Check your internet connection and run this again." ;;
    *)   die "Google answered with an unexpected status ($CODE). Try again in a minute." ;;
  esac

  # ---------------------------------------------------------------- save locally
  ( umask 077
    mkdir -p "$DIR" || exit 1
    printf '%s\n' "$KEY" > "$DIR/.key.$$" || exit 1
    chmod 600 "$DIR/.key.$$"
    mv -f "$DIR/.key.$$" "$KEYFILE" ) || die "Could not save the key in $DIR."
  say "Saved privately in $DIR (only Termux can read it)."
fi

# ---------------------------------------------------------------- hand over to the app
say "Sending the key to SHADOX AI..."
OUT="$(am start -W -n "$PKG_NAME/.ImportKeyActivity" --es key "$KEY" 2>&1)"
RC=$?
unset KEY

if [ "$RC" -ne 0 ] || printf '%s' "$OUT" | grep -qiE 'error|exception|does not exist|unable to'; then
  printf '\n'
  say "Could not open SHADOX AI. Is the APK installed?"
  say "Install SHADOX_AI.apk first, then run: bash setup.sh"
  say "(Your key stays saved in Termux, so you will not have to type it again.)"
  printf '\n'
  exit 1
fi

printf '\n'
say "Done. A dialog is open on your screen: tap SAVE."
say "Then tap the glowing orb and speak."
printf '\n'
