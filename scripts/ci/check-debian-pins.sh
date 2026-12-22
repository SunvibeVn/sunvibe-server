#!/usr/bin/env bash
# Tells when Debian has a security fix that an image of docker/ does not have (SV-220). The Dockerfiles install from
# snapshot.debian.org at a fixed date, so nothing else would: a build never fails or changes when a fix comes out.
#
#   check-debian-pins.sh
#
# Builds each docker/*/Dockerfile that installs Debian packages and compares every package in the image, the pinned ones,
# what they pull in and what the base image brought, with trixie-security (the suite of the image) as it is now.
# Exits 0 when none is behind; 1 when one is, naming the packages; 2 when it could not tell (no answer from Debian, a
# build that fails, an empty list). Every run first asks the same about an image that is known to be behind: if that one
# passes, the check is blind and says so with 2.
# Needs Docker and the network. The weekly job debian-pins.yml runs it; scripts/ops/README.md section 12 says what to do.
set -euo pipefail
cd "$(dirname "$0")/../.."
# Git Bash on Windows must not rewrite the paths inside the container's script
export MSYS_NO_PATHCONV=1

# debian:trixie-slim of 2026-10-27, behind since libc6 2.41-12+deb13u6. Never raise it: its age is its purpose.
readonly KNOWN_BEHIND="debian:trixie-slim@sha256:f6b08b09a05725f9431502d3b5714f5c4576e82c1a84fa1debe0c24a7e0c3ec4"

unknown() {
  echo "check-debian-pins.sh: cannot tell: $*" >&2
  exit 2
}

# Runs in the image as root: only the live security archive as source, and an update that fails when a list is missing
# or out of date (no Check-Valid-Until=false here: an old list would hide a fix).
inside='
set -euo pipefail
. /etc/os-release
[ "$ID" = debian ] || { echo "not Debian: $ID" >&2; exit 1; }
rm -rf /etc/apt/sources.list /etc/apt/sources.list.d/* /var/lib/apt/lists/*
echo "deb [signed-by=/usr/share/keyrings/debian-archive-keyring.gpg] http://deb.debian.org/debian-security ${VERSION_CODENAME}-security main" > /etc/apt/sources.list
apt-get update -qq -o APT::Update::Error-Mode=any -o Acquire::Retries=5 >&2
declare -A have fixed
while IFS="|" read -r state name version; do
  [ "$state" != "ii " ] || have[$name]=$version
done < <(dpkg-query -W -f "\${db:Status-Abbrev}|\${Package}:\${Architecture}|\${Version}\n")
listed=0
while read -r name version; do
  listed=$((listed + 1))
  mine=${have[$name]:-}
  [ -n "$mine" ] && dpkg --compare-versions "$mine" lt "${fixed[$name]:-$version}" || continue
  dpkg --compare-versions "$version" lt "${fixed[$name]:-$version}" || fixed[$name]=$version
done < <(apt-get indextargets --format "\$(FILENAME)" "Created-By: Packages" | while read -r list; do
  [ ! -e "$list" ] || /usr/lib/apt/apt-helper cat-file "$list"; echo
done | awk "/^Package: /{p=\$2} /^Architecture: /{a=\$2} /^Version: /{v=\$2} /^\$/{if (p) print p \":\" a, v; p=\"\"}")
for name in "${!fixed[@]}"; do echo "behind ${name%:*} ${have[$name]} ${fixed[$name]}"; done | sort
echo "compared ${#have[@]} $listed"
'

# Prints the "behind" lines of an image; stops the run when the answer is not a whole one
behind() {
  local answer
  answer="$(docker run --rm --user 0:0 --entrypoint bash "$1" -c "$inside" | tr -d '\r')" || return 2
  [[ "$(tail -n 1 <<< "$answer")" =~ ^compared\ [1-9][0-9]*\ [1-9][0-9]*$ ]] || return 2
  sed '$d' <<< "$answer"
}

known="$(behind "$KNOWN_BEHIND")" || unknown "no whole answer about $KNOWN_BEHIND"
grep -q '^behind libc6 ' <<< "$known" || unknown "an image known to be behind passes: the check is blind"

mapfile -t files < <(grep -lE 'apt-get .*install' docker/*/Dockerfile)
[ "${#files[@]}" -gt 0 ] || unknown "no docker/*/Dockerfile installs packages"
result=0
for file in "${files[@]}"; do
  folder="$(dirname "$file")"
  image="sunvibe-debian-pins:$(basename "$folder")"
  docker build -q -t "$image" "$folder" > /dev/null || unknown "$file does not build"
  lines="$(behind "$image")" || unknown "no whole answer about $file"
  if [ -z "$lines" ]; then
    echo "ok $file: no package is behind the Debian security archive"
    continue
  fi
  result=1
  while read -r _ name mine fix; do
    pinned=""
    ! grep -qE "^[[:space:]]+$(sed 's/[.+]/\\&/g' <<< "$name")=" "$file" || pinned=" (pinned)"
    echo "BEHIND $file: $name $mine, the fix is $fix$pinned"
  done <<< "$lines"
  names="$(cut -d' ' -f2 <<< "$lines" | tr '\n' ' ')"
  [ -z "${GITHUB_ACTIONS:-}" ] || echo "::error file=$file::Debian has security fixes for: ${names% }"
done
exit "$result"
