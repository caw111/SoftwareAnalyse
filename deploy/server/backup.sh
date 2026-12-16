#!/usr/bin/env bash
# The deployment and the timer share deploy.lock. Only completed, verified
# archives managed by this application participate in the three-file rotation.
set -Eeuo pipefail
umask 077

managed_dumps() {
  find backups -maxdepth 1 -regextype posix-extended -type f \
    -regex 'backups/(pre-([a-f0-9]{40}|search-phase1)|daily)-[0-9]{8}T[0-9]{6}Z\.dump' \
    -printf '%T@ %p\n' | sort -rn | cut -d' ' -f2
}

verify_dump() {
  local file=$1 signature
  [[ -s $file && ! -L $file ]] || return 1
  signature=$(stat -c '%d:%i:%s:%y' "$file") || return 1
  if [[ -f $file.verified && ! -L $file.verified && $(<"$file.verified") == "$signature" ]]; then return 0; fi
  compose exec -T db pg_restore --list <"$file" | awk '
    /TABLE DATA public work_revision / {works++}
    /TABLE DATA public search_term / {terms++}
    /TABLE DATA public flyway_schema_history / {history++}
    END {exit !(works && terms && history)}' || return 1
  # Reading the TOC alone misses truncated table data. Stream the entire archive.
  compose exec -T db pg_restore --exit-on-error --file=/dev/null <"$file" || return 1
  [[ $(stat -c '%d:%i:%s:%y' "$file") == "$signature" ]] || return 1
  [[ ! -L $file.verified ]] || return 1
  printf '%s\n' "$signature" >"$file.verified"
}

rotate_backups() {
  local file kept=0
  local -a dumps
  mapfile -t dumps < <(managed_dumps)
  for file in "${dumps[@]}"; do
    if (( kept < 3 )); then
      verify_dump "$file" || { echo "Unverified archive: $file. Rotation stopped." >&2; return 1; }
      kept=$((kept+1))
    else
      rm -f -- "$file" "$file.verified"
      echo "Retired $file"
    fi
  done
}

backup_catalog() {
  local kind=$1 file available_kib budget_kib largest_bytes dump_bytes today
  local -a dumps
  mkdir -p backups
  [[ -d backups && ! -L backups ]] || return 73
  mapfile -t dumps < <(managed_dumps)
  if [[ $kind == ordinary && ${#dumps[@]} -gt 0 ]]; then
    file=${dumps[0]}
    today=$(TZ=Asia/Shanghai date +%F)
    if [[ $(TZ=Asia/Shanghai date -r "$file" +%F) == "$today" ]] && verify_dump "$file"; then
      echo "Reusing verified backup $file"
      rotate_backups
      return
    fi
  fi
  # Leave room for WAL and migrations. Never discard the last good backup to make space.
  available_kib=$(df -Pk backups | awk 'NR == 2 {print $4}')
  [[ $available_kib =~ ^[0-9]+$ ]] || return 74
  budget_kib=$((available_kib - 12 * 1024 * 1024))
  largest_bytes=$(managed_dumps | while read -r file; do stat -c %s "$file"; done | sort -rn | sed -n '1p')
  if (( budget_kib <= 0 || budget_kib * 1024 < ${largest_bytes:-0} )); then
    echo 'Insufficient disk for a database backup with 12 GiB reserved.' >&2
    return 73
  fi
  local prefix=daily
  if [[ $kind != daily ]]; then
    compose up -d --no-build --pull missing --wait --wait-timeout 90 db
    prefix="pre-$revision"
  fi
  file="backups/$prefix-$(date -u +%Y%m%dT%H%M%SZ).dump"
  [[ ! -e $file && ! -L $file ]] || return 74
  partial=$(mktemp "backups/.$prefix-XXXXXXXX.partial")
  echo "Backing up database with a ${budget_kib} KiB limit."
  (
    ulimit -f "$budget_kib"
    compose exec -T db pg_dump -U academic -d academic -Fc >"$partial"
  )
  dump_bytes=$(stat -c %s "$partial")
  (( dump_bytes > 0 && dump_bytes < budget_kib * 1024 )) || return 74
  verify_dump "$partial" || return 74
  mv -- "$partial" "$file"
  mv -- "$partial.verified" "$file.verified"
  partial=
  rotate_backups
}

if [[ ${BASH_SOURCE[0]} == "$0" ]]; then
  [[ $EUID -eq 0 && $# == 0 ]] || exit 64
  readonly root=/opt/academic-platform
  cd "$root"
  exec 9>>deploy.lock
  flock -w 9000 9 || exit 75
  [[ -f release.env ]] || exit 0
  compose() { docker compose --env-file "$root/secrets.env" --env-file "$root/release.env" -f "$root/compose.yml" "$@"; }
  partial=
  trap 'if [[ -n $partial ]]; then rm -f -- "$partial" "$partial.verified"; fi' EXIT
  backup_catalog daily
fi
