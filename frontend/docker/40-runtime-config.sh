#!/bin/sh
set -eu

: "${API_URL:?API_URL must be set}"

escaped_api_url=$(printf '%s' "$API_URL" | sed 's/[\\&|]/\\&/g')
# Substitute a JavaScript boolean, never arbitrary environment input.
transcription=false
if [ "${CV_CHAT_TRANSCRIPTION_ENABLED:-false}" = true ]; then
  transcription=true
fi
playback=false
if [ "${CV_CHAT_PLAYBACK_ENABLED:-false}" = true ]; then
  playback=true
fi
sed -e "s|__API_URL__|${escaped_api_url}|g" \
  -e "s|__CV_CHAT_TRANSCRIPTION__|${transcription}|g" \
  -e "s|__CV_CHAT_PLAYBACK__|${playback}|g" \
  /opt/nevgiu/runtime-config.template.js \
  > /usr/share/nginx/html/runtime-config.js
