#!/usr/bin/env bash
# SHADOX AI - API key setup (run in Termux, after the APK is installed).
#
#   bash setup.sh                  first-time setup (asks for both keys; reuses saved ones)
#   bash setup.sh --change         re-enter both keys
#   bash setup.sh --change gemini  re-enter only the Gemini key
#   bash setup.sh --change eleven  re-enter only the ElevenLabs key
#   (bash change_api.sh does the same as --change)
#
# Keys are typed hidden, checked against Google / ElevenLabs, saved in private files
# (mode 600) and handed to the SHADOX AI app, which stores them encrypted in the Android
# Keystore. Keys are never printed, never logged and never inside the APK.

set +x
set -u

PKG_NAME="com.shadox.ai"
DIR="${SHADOX_HOME:-$HOME/.shadox}"
GFILE="$DIR/gemini_key"
EFILE="$DIR/eleven_key"
GEMINI_URL="https://generativelanguage.googleapis.com/v1beta/models?pageSize=1"
ELEVEN_URL="https://api.elevenlabs.io/v1/models"

CHANGE=0
WHICH="both"
if [ "${1:-}" = "--change" ]; then
  CHANGE=1
  WHICH="${2:-both}"
  case "$WHICH" in both|gemini|eleven) ;; *) printf 'Usage: bash setup.sh --change [gemini|eleven]\n'; exit 1 ;; esac
fi

die() { printf '\n  x %s\n\n' "$1" >&2; exit 1; }
say() { printf '  %s\n' "$1"; }

TMP="$(mktemp 2>/dev/null || echo "$HOME/.shadox_tmp.$$")"
trap 'rm -f "$TMP"; unset GKEY EKEY' EXIT

printf '\n'
if [ "$CHANGE" = 1 ]; then printf '  SHADOX AI - Change API Keys\n'; else printf '  SHADOX AI - First Time Setup\n'; fi
printf '  ----------------------------\n\n'

if ! command -v curl >/dev/null 2>&1; then
  say "Installing curl..."
  pkg install -y curl >/dev/null 2>&1 || die "Could not install curl. Run: pkg install curl"
fi
command -v am >/dev/null 2>&1 || die "The 'am' command is missing. Run this inside Termux on the phone."

GKEY=""
EKEY=""

saved() { [ -s "$1" ] && tr -d '\r\n ' < "$1"; }

store() { # store <file> <value>
  ( umask 077
    mkdir -p "$DIR" || exit 1
    printf '%s\n' "$2" > "$DIR/.k.$$" || exit 1
    chmod 600 "$DIR/.k.$$"
    mv -f "$DIR/.k.$$" "$1" ) || die "Could not save in $DIR."
}

ask_hidden() { # ask_hidden "<prompt>"  -> value in $REPLY_KEY
  printf '  %s ' "$1"
  IFS= read -r -s REPLY_KEY
  printf '\n'
  REPLY_KEY="$(printf '%s' "$REPLY_KEY" | tr -d '[:space:]')"
}

shape_ok() { printf '%s' "$1" | grep -Eq '^[A-Za-z0-9_.-]{20,200}$'; }

# curl with the key passed through stdin so it never shows in a process list
http_code() { # http_code <header-name> <key> <url>
  printf 'header = "%s: %s"\n' "$1" "$2" \
    | curl -sS -o "$TMP" -w '%{http_code}' --max-time 20 -K - "$3" 2>/dev/null || printf '000'
}

# ---------------------------------------------------------------- Gemini
if [ "$WHICH" = both ] || [ "$WHICH" = gemini ]; then
  if [ "$CHANGE" = 0 ] && GKEY="$(saved "$GFILE")" && [ -n "$GKEY" ]; then
    say "Gemini key already saved - reusing it."
  else
    GKEY=""
    say "Get a free Gemini key at: https://aistudio.google.com/apikey"
    printf '\n'
    ask_hidden "Enter your Google Gemini API Key:"
    GKEY="$REPLY_KEY"; REPLY_KEY=""
    [ -n "$GKEY" ] || die "No Gemini key entered."
    case "$GKEY" in
      sk-ant-*|gsk_*|sk-*|sk_*) die "That looks like a key for a different service. A Gemini key comes from aistudio.google.com/apikey." ;;
    esac
    shape_ok "$GKEY" || die "That does not look like a Gemini API key."
    say "Checking the Gemini key with Google..."
    CODE="$(http_code x-goog-api-key "$GKEY" "$GEMINI_URL")"
    case "$CODE" in
      200) say "Gemini key accepted." ;;
      429) say "Gemini key accepted (quota busy right now)." ;;
      400|401|403) die "Google rejected the Gemini key. Create a new one at aistudio.google.com/apikey and run this again." ;;
      000) die "Could not reach Google. Check your internet connection and run this again." ;;
      *)   die "Google answered with an unexpected status ($CODE). Try again in a minute." ;;
    esac
    store "$GFILE" "$GKEY"
    say "Gemini key saved privately in $DIR."
  fi
  printf '\n'
fi

# ---------------------------------------------------------------- ElevenLabs
if [ "$WHICH" = both ] || [ "$WHICH" = eleven ]; then
  if [ "$CHANGE" = 0 ] && EKEY="$(saved "$EFILE")" && [ -n "$EKEY" ]; then
    say "ElevenLabs key already saved - reusing it."
  else
    EKEY=""
    say "Get an ElevenLabs key at: https://elevenlabs.io/app/settings/api-keys"
    say "(Press Enter with nothing typed to skip; SHADOX then uses the phone's own voice.)"
    printf '\n'
    ask_hidden "Enter your ElevenLabs API Key:"
    EKEY="$REPLY_KEY"; REPLY_KEY=""
    if [ -z "$EKEY" ]; then
      say "Skipped. You can add it later with: bash change_api.sh eleven"
    else
      case "$EKEY" in
        sk-ant-*|gsk_*|AIza*) die "That looks like a key for a different service. An ElevenLabs key usually starts with sk_." ;;
      esac
      shape_ok "$EKEY" || die "That does not look like an ElevenLabs API key."
      say "Checking the ElevenLabs key..."
      CODE="$(http_code xi-api-key "$EKEY" "$ELEVEN_URL")"
      case "$CODE" in
        200) say "ElevenLabs key accepted." ;;
        401|403)
          if grep -q 'missing_permissions' "$TMP" 2>/dev/null; then
            say "Key accepted (it has restricted permissions - make sure Text to Speech is allowed)."
          else
            die "ElevenLabs rejected the key. Check it at elevenlabs.io/app/settings/api-keys and run this again."
          fi ;;
        000) die "Could not reach ElevenLabs. Check your internet connection and run this again." ;;
        *)   die "ElevenLabs answered with an unexpected status ($CODE). Try again in a minute." ;;
      esac
      store "$EFILE" "$EKEY"
      say "ElevenLabs key saved privately in $DIR."
    fi
  fi
  printf '\n'
fi

# ---------------------------------------------------------------- gather what to send
[ -n "$GKEY" ] || GKEY="$(saved "$GFILE")"
[ -n "$EKEY" ] || EKEY="$(saved "$EFILE")"
[ -n "$GKEY" ] || die "No Gemini key is saved yet. Run: bash setup.sh"

say "Sending the keys to SHADOX AI..."
if [ -n "$EKEY" ]; then
  OUT="$(am start -W -n "$PKG_NAME/.ImportKeyActivity" --es gemini "$GKEY" --es eleven "$EKEY" 2>&1)"; RC=$?
else
  OUT="$(am start -W -n "$PKG_NAME/.ImportKeyActivity" --es gemini "$GKEY" 2>&1)"; RC=$?
fi
unset GKEY EKEY

if [ "$RC" -ne 0 ] || printf '%s' "$OUT" | grep -qiE 'error|exception|does not exist|unable to'; then
  printf '\n'
  say "Could not open SHADOX AI. Is the APK installed?"
  say "Install SHADOX_AI.apk first, then run: bash setup.sh"
  say "(Your keys stay saved in Termux, so you will not have to type them again.)"
  printf '\n'
  exit 1
fi

printf '\n'
say "Done. A dialog is open on your screen: tap SAVE."
say "Then tap the glowing orb and speak."
printf '\n'
