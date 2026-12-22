#!/usr/bin/env bash
# Tells when Debian has a newer package than an image of docker/ holds (SV-220). The Dockerfiles install from
# snapshot.debian.org at a fixed date, so nothing else would: a build never fails or changes when a fix comes out.
#
#   check-debian-pins.sh
#
# Builds each docker/*/Dockerfile that starts from Debian and compares every package in the image, the pinned ones,
# what they pull in and what the base image brought, with the security archive and the stable archive of its Debian version
# as they are now. Both, because Debian ships some security fixes in a point release only, never in the security archive.
# Exits 0 when none is behind; 1 when one is, naming the packages; 2 when it could not tell (no answer from Debian, a
# build that fails, an empty list). Every run first asks the same about an image that is known to be behind: if that one
# passes, the check is blind and says so with 2.
# Needs Docker and the network. The weekly job debian-pins.yml runs it; scripts/ops/README.md section 12 says what to do.
set -euo pipefail
cd "$(dirname "$0")/../.."
# Git Bash on Windows must not rewrite the paths inside the container's script
export MSYS_NO_PATHCONV=1

# debian:trixie-slim of 2026-10-27. Behind in the security archive (libc6 2.41-12+deb13u6) and, with base-files of 13.8, in
# the stable archive alone. Never raise it: its age is its purpose.
readonly KNOWN_BEHIND="debian:trixie-slim@sha256:f6b08b09a05725f9431502d3b5714f5c4576e82c1a84fa1debe0c24a7e0c3ec4"

unknown() {
  echo "check-debian-pins.sh: cannot tell: $*" >&2
  exit 2
}

# Runs in the image as root: only the two live archives as sources, and an update that fails when a list is missing
# or, for the security archive, out of date (no Check-Valid-Until=false here: an old list would hide a fix). Each list goes through a file, so a
# command that dies half-way ends the script instead of leaving a short list. A package is behind by its own version (a
# rebuild) or by that of its source (a fix whose binary package has another name). The last line counts the packages of
# the image and of each archive.
inside='
set -euo pipefail
. /etc/os-release
[ "$ID" = debian ] || { echo "not Debian: $ID" >&2; exit 1; }
rm -rf /etc/apt/sources.list /etc/apt/sources.list.d/* /var/lib/apt/lists/*
for archive in "debian-security ${VERSION_CODENAME}-security" "debian ${VERSION_CODENAME}"; do
  echo "deb [signed-by=/usr/share/keyrings/debian-archive-keyring.gpg] http://deb.debian.org/$archive main"
done > /etc/apt/sources.list
apt-get update -qq -o APT::Update::Error-Mode=any -o Acquire::Retries=5 >&2
work=$(mktemp -d)
apt-get indextargets --format "\$(FILENAME)" "Created-By: Packages" > "$work/lists"
: > "$work/security"; : > "$work/stable"
while read -r list; do
  case "$list" in *debian-security*) archive=security ;; *) archive=stable ;; esac
  [ ! -e "$list" ] || { /usr/lib/apt/apt-helper cat-file "$list"; echo; } >> "$work/$archive"
done < "$work/lists"
awk "/^Package: /{p=\$2; s=\$2; f=\"\"} /^Source: /{s=\$2; f=\$3} /^Version: /{v=\$2}
  /^\$/{if (p) {gsub(/[()]/, \"\", f); print \"source:\" s, (f ? f : v); print p, v} p=\"\"}" \
  "$work/security" "$work/stable" > "$work/newest"
dpkg-query -W -f "\${db:Status-Status} \${Package} \${Version} \${source:Package} \${source:Version}\n" > "$work/installed"
declare -A newest
while read -r name version; do
  [ -n "${newest[$name]:-}" ] && dpkg --compare-versions "$version" le "${newest[$name]}" || newest[$name]=$version
done < "$work/newest"
older() { [ -n "$2" ] && dpkg --compare-versions "$1" lt "$2"; }
installed=0
while read -r state name version source source_version; do
  [ "$state" = installed ] || continue
  installed=$((installed + 1))
  if older "$version" "${newest[$name]:-}"; then echo "behind $name $version ${newest[$name]}"
  elif older "$source_version" "${newest[source:$source]:-}"; then echo "behind $name $source_version ${newest[source:$source]}"; fi
done < "$work/installed"
echo "compared $installed $(grep -c "^Package: " "$work/security") $(grep -c "^Package: " "$work/stable")"
'

# Prints the "behind" lines of an image; stops the run when the answer is not a whole one
behind() {
  local answer
  answer="$(docker run --rm --user 0:0 --entrypoint bash "$1" -c "$inside" | tr -d '\r')" || return 2
  [[ "$(tail -n 1 <<< "$answer")" =~ ^compared(\ [1-9][0-9]*){3}$ ]] || return 2
  sed '$d' <<< "$answer"
}

known="$(behind "$KNOWN_BEHIND")" || unknown "no whole answer about $KNOWN_BEHIND"
for name in libc6 base-files; do
  grep -q "^behind $name " <<< "$known" || unknown "$name of an image known to be behind passes: the check is blind"
done

mapfile -t files < <(grep -lE '^FROM ([^ ]*/)?debian[:@]' docker/*/Dockerfile)
[ "${#files[@]}" -gt 0 ] || unknown "no docker/*/Dockerfile starts from Debian"
result=0
for file in "${files[@]}"; do
  folder="$(dirname "$file")"
  image="sunvibe-debian-pins:$(basename "$folder")"
  docker build -q -t "$image" "$folder" > /dev/null || unknown "$file does not build"
  lines="$(behind "$image")" || unknown "no whole answer about $file"
  if [ -z "$lines" ]; then
    echo "ok $file: no package is behind Debian"
    continue
  fi
  result=1
  while read -r _ name mine fix; do
    pinned=""
    ! grep -qE "^[[:space:]]+$(sed 's/[.+]/\\&/g' <<< "$name")=" "$file" || pinned=" (pinned)"
    echo "BEHIND $file: $name $mine, Debian has $fix$pinned"
  done <<< "$lines"
  names="$(cut -d' ' -f2 <<< "$lines" | tr '\n' ' ')"
  [ -z "${GITHUB_ACTIONS:-}" ] || echo "::error file=$file::Debian has newer versions of: ${names% }"
done
exit "$result"
