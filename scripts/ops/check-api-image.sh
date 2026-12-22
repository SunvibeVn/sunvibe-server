#!/usr/bin/env bash
# Checks an API image before it is deployed (SV-218; scripts/ops/README.md section 12).
#
#   check-api-image.sh <image> [<commit>]
#
# The image names the commit it was built from (the full 40 digits of <commit>, when given), its process is not root,
# nothing named like a secret has a value in its environment, its labels or its build history, no URL there carries a
# password, and /opt/sunvibe holds only app.jar, which the process cannot change. Prints one line and exits 0, or says what
# is wrong and exits 1 (2 on a bad command line). It prints names, never a value. It does not look into the jar, nor for
# known vulnerabilities in the packages of the image.
set -euo pipefail

usage() {
  sed -n '4,4p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}
fail() {
  echo "check-api-image.sh: $*" >&2
  exit 1
}
[ $# -ge 1 ] && [ $# -le 2 ] && [ -n "$1" ] && [[ "$1" != -* ]] || usage
[ $# -eq 1 ] || [[ "$2" =~ ^[0-9a-f]{40}$ ]] || usage
image="$1"

# NAME=value, also as a JVM property, whose name says secret and whose value is not empty: the names only
secret_names() {
  local text
  text="$(cat)"
  {
    grep -oiE '[a-z0-9_.-]*(secret|password|passwd|token|credential|[_.-]key|apikey)[a-z0-9_.-]*=[^[:space:]]+' <<< "$text" | cut -d= -f1 | sort -u
    ! grep -qE '://[^/[:space:]:@]*:[^/[:space:]@]+@' <<< "$text" || echo "a URL with a password"
  } | tr '\n' ' ' || true
}

docker image inspect -f '{{.Id}}' "$image" > /dev/null 2>&1 || fail "no image $image on this machine"

revision="$(docker image inspect -f '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$image")"
[[ "$revision" =~ ^[0-9a-f]{40}$ ]] || fail "$image names no commit (label org.opencontainers.image.revision)"
[ $# -eq 1 ] || [ "$revision" = "$2" ] || fail "$image was built from $revision, not from $2"

user="$(docker image inspect -f '{{.Config.User}}' "$image")"
case "${user%%:*}" in
  ""|0|root) fail "$image runs as root" ;;
esac
# A runtime can only prove "not root" from a number
[[ "$user" =~ ^[1-9][0-9]*(:[1-9][0-9]*)?$ ]] || fail "the user of $image is not a number: $user"

names="$(docker image inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$image" | secret_names)"
[ -z "$names" ] || fail "the environment of $image has a value for: $names"
names="$(docker image inspect -f '{{range $name, $value := .Config.Labels}}{{$name}}={{println $value}}{{end}}' "$image" | secret_names)"
[ -z "$names" ] || fail "the labels of $image have a value for: $names"
names="$(docker history --no-trunc --format '{{.CreatedBy}}' "$image" | secret_names)"
[ -z "$names" ] || fail "the build history of $image has a value for: $names"

inside="$(docker run --rm --network none --read-only --cap-drop ALL --entrypoint sh "$image" -c \
  'echo "uid $(id -u)"; echo "jar $(stat -c "%u:%g %a" /opt/sunvibe/app.jar)"; echo "files $(ls -A /opt/sunvibe | tr "\n" " ")"')" \
  || fail "cannot look inside $image"
inside="$(printf '%s\n' "$inside" | tr -d '\r' | sed 's/ *$//')"
! grep -qx 'uid 0' <<< "$inside" || fail "$image runs as root"
grep -qx "uid ${user%%:*}" <<< "$inside" || fail "$image does not run as ${user%%:*}"
grep -qx 'jar 0:0 444' <<< "$inside" || fail "the jar of $image is not root's and read-only"
grep -qx 'files app.jar' <<< "$inside" || fail "/opt/sunvibe of $image does not hold only app.jar"

echo "ok $image: commit $revision, user $user"
