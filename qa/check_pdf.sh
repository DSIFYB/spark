#!/usr/bin/env bash
# Run after exporting a known fixture with the installed Android app.
set -euo pipefail
PDF="${1:?Usage: check_pdf.sh file [minimum_pages] [text_to_find]}"
MIN="${2:-1}"
NEEDLE="${3:-}"
[[ "$MIN" =~ ^[1-9][0-9]*$ ]]
[[ -f "$PDF" && "$(head -c5 "$PDF")" == '%PDF-' ]]
SIZE="$(stat -c %s "$PDF")"
[[ "$SIZE" -gt 100 && "$SIZE" -le 16777216 ]]
INFO="$(pdfinfo "$PDF")"
PAGES="$(awk '/^Pages:/{print $2}' <<<"$INFO")"
[[ "$PAGES" =~ ^[1-9][0-9]*$ && "$PAGES" -ge "$MIN" && "$PAGES" -le 150 ]]
if [[ -n "$NEEDLE" ]]; then
  CONTENT="$(pdftotext -layout "$PDF" -)"
  grep -Fq "$NEEDLE" <<<"$CONTENT"
fi
printf 'PASS: PDF opens, bounded file size and page count (%s), requested text present if supplied.\n' "$PAGES"
