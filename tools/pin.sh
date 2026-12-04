#!/usr/bin/env bash
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
dst=$root/third_party/funeos
funeos=${FUNEOS:-$HOME/pers/funeos}

usage() {
    echo "usage: tools/pin.sh <funeos rev> | tools/pin.sh --spec <funeos rev> | tools/pin.sh --fw <funeos rev> | tools/pin.sh draft" >&2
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

keys() {
    local ids id
    ids=$(git -C "$funeos" show "$1:build/sign/keys.txt" | awk -v k="$2" '$3 == k && ($4 == "sign" || $4 == "next") { print $2 }')
    [ -n "$ids" ] || { echo "pin.sh: no $2 sign or next key in build/sign/keys.txt at $1" >&2; exit 1; }
    for id in $ids; do
        [[ $id =~ ^[0-9a-f]{16}$ ]] || { echo "pin.sh: $2 key id $id in build/sign/keys.txt at $1 is not 16 hex" >&2; exit 1; }
    done
    echo "$ids"
}

fw() {
    local rev d=$dst/fw fws feeds id f
    rev=$(git -C "$funeos" rev-parse --verify "$1^{commit}")
    git -C "$funeos" cat-file -e "$rev:build/sign/keys.txt" 2>/dev/null || { echo "pin.sh: no build/sign/keys.txt at $rev" >&2; exit 1; }
    fws=$(keys "$rev" firmware)
    feeds=$(keys "$rev" feed)
    for f in $(printf 'build/sign/fw-keys/%s.pub\n' $fws) $(printf 'build/sign/feed-keys/%s.pub\n' $feeds) build/release/fwseq-vectors.txt build/release/fwsig-vectors.txt build/release/plsig-vectors.txt; do
        git -C "$funeos" cat-file -e "$rev:$f" 2>/dev/null || { echo "pin.sh: no $f at $rev" >&2; exit 1; }
    done
    rm -rf "${d:?}"
    mkdir -p "$d/fw-keys" "$d/feed-keys"
    show "$rev" build/sign/keys.txt fw/keys.txt
    for id in $fws; do show "$rev" "build/sign/fw-keys/$id.pub" "fw/fw-keys/$id.pub"; done
    for id in $feeds; do show "$rev" "build/sign/feed-keys/$id.pub" "fw/feed-keys/$id.pub"; done
    show "$rev" build/release/fwseq-vectors.txt fw/fwseq-vectors.txt
    show "$rev" build/release/fwsig-vectors.txt fw/fwsig-vectors.txt
    show "$rev" build/release/plsig-vectors.txt fw/plsig-vectors.txt
    {
        echo "commit $rev"
        for f in keys.txt $(printf 'fw-keys/%s.pub\n' $fws) $(printf 'feed-keys/%s.pub\n' $feeds) fwseq-vectors.txt fwsig-vectors.txt plsig-vectors.txt; do
            echo "$f $(sha256sum "$d/$f" | cut -d' ' -f1)"
        done
    } > "$d/PIN.tmp"
    mv "$d/PIN.tmp" "$d/PIN"
    cat "$d/PIN"
}

case "${1:-}" in
    --fw)
        [ $# -eq 2 ] || usage
        fw "$2"
        exit 0
        ;;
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
