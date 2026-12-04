#!/usr/bin/env bash
# Retry dependency throttling only; compiler, test and verification failures keep their exit code.
set -euo pipefail

log=$(mktemp)
trap 'rm -f "$log"' EXIT

central_throttling_only() {
  awk '
    failure {
      line = tolower($0)
      if (line ~ /there were failing tests|[0-9]+ tests completed, [1-9][0-9]* failed|compilation failed|verification failed|could not find|no matching variant/) blocked = 1
    }
    /^\* What went wrong:/ { failure = 1; next }
    /^\* Try:/ { failure = 0 }
    failure && /Could not (resolve|download)/ { resolving = 1 }
    failure && /Could not (GET|HEAD) / {
      requests++
      central = 0
      if ($0 ~ /Could not (GET|HEAD) \047https:\/\/(repo\.maven\.apache\.org|repo1\.maven\.org)\/maven2\/[^\047[:space:]]+\047/) central = NR
    }
    failure && /Received status code / {
      if (central && NR - central <= 1 && /Received status code 429 from server:/) throttled++
      else blocked = 1
      central = 0
    }
    END { exit !(resolving && requests > 0 && requests == throttled && !blocked) }
  ' "$log"
}

for retry in 0 1 2; do
  if bash ./gradlew "$@" 2>&1 | tee "$log"; then
    exit 0
  else
    codes=("${PIPESTATUS[@]}")
  fi
  status=${codes[0]}
  if (( codes[1] != 0 )); then
    if (( status == 0 )); then exit "${codes[1]}"; fi
    exit "$status"
  fi
  if (( status >= 128 || retry == 2 )) || ! central_throttling_only; then
    exit "$status"
  fi
  delay=$((30 * (retry + 1)))
  printf 'Maven Central dependency HTTP 429: retry %s/2 in %ss.\n' "$((retry + 1))" "$delay" >&2
  sleep "$delay"
done
