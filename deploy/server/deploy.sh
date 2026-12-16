#!/usr/bin/env bash
set -Eeuo pipefail
umask 077
[[ $EUID -eq 0 && $# -eq 2 && $1 =~ ^[0-9a-f]{40}$ && $2 =~ ^sha256:[0-9a-f]{64}$ ]] || exit 64
readonly root=/opt/academic-platform
readonly revision=$1 digest=$2
readonly image="ghcr.io/caw111/softwareanalyse-api@$digest"
cd "$root"
readonly lib=/usr/local/lib/academic-platform
source "$lib/backup.sh"
exec 9>>deploy.lock
flock -w 2400 9 || { echo 'Another deployment is active.' >&2; exit 75; }

auth_dir=
partial=
cleanup() {
  unset registry_token
  if [[ -n $partial ]]; then
    rm -f -- "$partial" "$partial.verified"
  fi
  if [[ -n $auth_dir ]]; then
    [[ $auth_dir == /* && ${auth_dir%/*} == "$root" && ${auth_dir##*/} =~ ^\.registry-auth\.[A-Za-z0-9]{6}$ ]] || {
      echo 'Refusing to clean an invalid registry directory.' >&2
      return 1
    }
    rm -rf -- "$auth_dir" 9>&-
  fi
  exec 9>&-
}
trap cleanup EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

# The workflow sends two bounded lines followed by the verified web bundle.
IFS= read -r -t 15 -n 128 registry_user
IFS= read -r -t 15 -n 8192 registry_token
[[ $registry_user =~ ^[A-Za-z0-9-]{1,39}$ && ${#registry_token} -ge 20 && ${#registry_token} -lt 8192 ]] || exit 65
auth_dir=$(mktemp -d "$root/.registry-auth.XXXXXX")
web_archive=$auth_dir/web.tar.gz
timeout 120s head -c 8388609 >"$web_archive"
(( $(stat -c %s "$web_archive") <= 8388608 )) || exit 65
export DOCKER_CONFIG=$auth_dir
printf '%s' "$registry_token" | timeout --signal=TERM --kill-after=10s 60s docker login ghcr.io --username "$registry_user" --password-stdin >/dev/null 9>&-
unset registry_token

timeout --signal=TERM --kill-after=10s 3600s docker pull "$image" 9>&-
labels=$(timeout --signal=TERM --kill-after=10s 30s docker image inspect "$image" --format '{{index .Config.Labels "org.opencontainers.image.revision"}}|{{index .Config.Labels "io.academic.backend"}}|{{index .Config.Labels "io.academic.migrations"}}|{{index .Config.Labels "io.academic.web"}}' 9>&-)
IFS='|' read -r actual_revision backend migrations web <<<"$labels"
[[ $actual_revision == "$revision" ]] || {
  echo 'Image revision does not match the tested commit.' >&2; exit 65;
}

compose() { docker compose --env-file "$root/secrets.env" --env-file "$root/release.env" -f "$root/compose.yml" "$@"; }
# Legacy releases have no trustworthy fingerprints. Force a pre-migration dump.
has_web=false
if [[ -n $backend || -n $migrations || -n $web || -s $web_archive ]]; then
  [[ $web =~ ^[0-9a-f]{64}$ && $backend =~ ^[0-9a-f]{64}$ && $migrations =~ ^[0-9a-f]{64}$ ]] || exit 65
  [[ $(sha256sum "$web_archive" | cut -d' ' -f1) == "$web" ]] || exit 65
  has_web=true
elif [[ -L web/public/.live ]]; then
  echo 'Missing web archive for a gateway-managed release.' >&2
  exit 65
fi
activate_web() {
  if $has_web; then python3 "$lib/web-release.py" "$web_archive"; fi
}

mkdir -p backups releases
previous=false
if [[ -f release.env ]]; then
  kind=migration
  if $has_web && grep -Fxq "MIGRATIONS_HASH=$migrations" release.env; then
    kind=ordinary
    if grep -Fxq "BACKEND_HASH=$backend" release.env; then
      # Compare with the last running backend, even when main skipped commits.
      if ! activate_web; then
        printf '%s %s %s web-failed\n' "$(date -u +%FT%TZ)" "$revision" "$digest" >>deployments.log
        exit 1
      fi
      sed '/^WEB_RELEASE_SHA=/d' release.env >release.next.env
      printf 'WEB_RELEASE_SHA=%s\n' "$revision" >>release.next.env
      mv release.next.env release.env
      cp release.env "releases/${revision}.env"
      printf '%s %s %s web-success\n' "$(date -u +%FT%TZ)" "$revision" "$digest" >>deployments.log
      echo "Deployed web $revision without restarting the API."
      exit 0
    fi
  fi
  backup_catalog "$kind"
  cp release.env release.previous.env
  previous=true
fi
printf 'API_IMAGE=%s\nRELEASE_SHA=%s\n' "$image" "$revision" >release.next.env
mv release.next.env release.env
verify_release() {
  compose up -d --no-build --pull missing --wait --wait-timeout 1320 &&
    curl --fail --silent --show-error --max-time 10 http://127.0.0.1:8081/actuator/health/readiness >/dev/null &&
    curl --fail --silent --show-error --max-time 10 http://127.0.0.1:18081/api/reference >/dev/null &&
    curl --fail --silent --show-error --max-time 10 --noproxy '*' --cacert "$root/tls/server-ca.pem" --connect-to 1.94.41.142:8080:127.0.0.1:8080 https://1.94.41.142:8080/api/reference >/dev/null
}
if verify_release && activate_web; then
  # An interrupted or failed first attempt must never authorize a web-only retry.
  if $has_web; then
    cp release.env release.next.env
    printf 'BACKEND_HASH=%s\nMIGRATIONS_HASH=%s\nWEB_RELEASE_SHA=%s\n' "$backend" "$migrations" "$revision" >>release.next.env
    mv release.next.env release.env
  fi
  cp release.env "releases/${revision}.env"
  printf '%s %s %s success\n' "$(date -u +%FT%TZ)" "$revision" "$digest" >>deployments.log
  echo "Deployed $revision; readiness and public API passed."
else
  echo "Deployment $revision failed health verification." >&2
  if $previous; then
    cp release.previous.env release.env
    if verify_release; then
      echo 'Previous application image restored; database remains at its migrated schema.' >&2
    else
      echo 'Application rollback failed; operator intervention required. Database was not restored.' >&2
    fi
  fi
  printf '%s %s %s failed\n' "$(date -u +%FT%TZ)" "$revision" "$digest" >>deployments.log
  exit 1
fi
