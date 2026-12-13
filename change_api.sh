#!/usr/bin/env bash
# Change your SHADOX AI Gemini API key (it powers both the AI brain and the voice).
#   bash change_api.sh
cd "$(dirname "$0")" || exit 1
exec bash ./setup.sh --change
