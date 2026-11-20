#!/usr/bin/env bash
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
dst=$root/third_party/funeos
funeos=${FUNEOS:-$HOME/pers/funeos}

usage() {
    echo "usage: tools/pin.sh <funeos rev> | tools/pin.sh --spec <funeos rev> | tools/pin.sh draft" >&2
    exit 2
}

spec=$(sed -n "s/^commit\.spec //p" "$dst/PIN")

show() { git -C "$funeos" show "$1:$2" > "$dst/$3"; }

lrc_check() {
    local rc=0
    FUNEOS="$(cd "$funeos" && pwd)" "$root/kit/tools/funeos-sync.sh" lrc "$1" --source "$root/kit/core/src/test/resources/lrc/SOURCE" || rc=$?
    case $rc in
        0) ;;
        1)
            echo "pin.sh: the funeOS lrc sources at $1 differ from the kit's lrc SOURCE; the Lrc port is the kit's" >&2
            exit 1
            ;;
        *)
            echo "pin.sh: the kit's lrc check failed with rc $rc at $1" >&2
            exit "$rc"
            ;;
    esac
}

pin() {
    spec=$(git -C "$funeos" rev-parse --verify "$1^{commit}")
    lrc_check "$spec"
    show "$spec" player/link/proto.txt proto.txt
    show "$spec" player/link/vectors.txt vectors.txt
}

case "${1:-}" in
    draft)
        [ $# -eq 1 ] || usage
        spec=draft
        ;;
    --spec)
        [ $# -eq 2 ] || usage
        pin "$2"
        ;;
    "")
        usage
        ;;
    *)
        [ $# -eq 1 ] || usage
        pin "$1"
        ;;
esac

{
    echo "commit.spec $spec"
    for f in proto.txt vectors.txt; do
        echo "$f $(sha256sum "$dst/$f" | cut -d' ' -f1)"
    done
} > "$dst/PIN.tmp"
mv "$dst/PIN.tmp" "$dst/PIN"
cat "$dst/PIN"
echo "pin.sh: now run ./gradlew :proto:gen"
