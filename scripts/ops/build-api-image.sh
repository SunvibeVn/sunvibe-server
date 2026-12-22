#!/usr/bin/env bash
# Builds the API image of the commit that is checked out (SV-218; scripts/ops/README.md section 12).
#
#   build-api-image.sh [<image>]
#
# Builds docker/api/Dockerfile as sunvibe-api:unchecked-<first 12 digits of the commit> and runs check-api-image.sh on the
# result; only an image that passes gets the name sunvibe-api:<the 12 digits>, and <image> when given. The image names its
# commit in the label org.opencontainers.image.revision, so Docker gets the files of the commit (git archive), never those
# of the folder, and a checkout with an uncommitted or untracked file is refused (exit 1): whoever builds it expects that
# file in the image. It pushes nothing; exit 2 is a bad command line.
set -euo pipefail

usage() {
  sed -n '4,4p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}
[ $# -le 1 ] && [[ "${1:-}" != -* ]] || usage

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$here/../.."
state="$(git status --porcelain --untracked-files=normal)"
if [ -n "$state" ]; then
  echo "build-api-image.sh: uncommitted or untracked files; build from a clean checkout" >&2
  exit 1
fi
commit="$(git rev-parse HEAD)"
image="sunvibe-api:unchecked-${commit:0:12}"

if ! git -c core.autocrlf=false archive --format=tar "$commit" \
  | DOCKER_BUILDKIT=1 docker build -f docker/api/Dockerfile --build-arg "GIT_COMMIT=$commit" -t "$image" -; then
  echo "build-api-image.sh: the build failed" >&2
  exit 1
fi
"$here/check-api-image.sh" "$image" "$commit"
for name in "sunvibe-api:${commit:0:12}" "$@"; do
  docker tag "$image" "$name"
  echo "tagged $name"
done
