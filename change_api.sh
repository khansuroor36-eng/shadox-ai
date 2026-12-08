#!/usr/bin/env bash
# Change your SHADOX AI API keys.
#   bash change_api.sh            change both keys
#   bash change_api.sh gemini     change only the Gemini key
#   bash change_api.sh eleven     change only the ElevenLabs key
cd "$(dirname "$0")" || exit 1
exec bash ./setup.sh --change "${1:-both}"
