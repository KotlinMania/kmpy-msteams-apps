#!/usr/bin/env bash
set -euo pipefail

root=$(cd -- "$(dirname -- "$0")/.." && pwd)
cli=${PYTHON_KOTLIN_ANTLR:-"$root/../python-kotlin-antlr/build/local-python-proof/python-kotlin-antlr.kexe"}

if [[ ! -x "$cli" ]]; then
    echo "Missing runnable python-kotlin-antlr native CLI: $cli" >&2
    exit 1
fi

check_only=false
case "${1:-}" in
    "")
        ;;
    --check)
        check_only=true
        ;;
    *)
        echo "Usage: $0 [--check]" >&2
        exit 1
        ;;
esac

if [[ $# -gt 1 ]]; then
    echo "Usage: $0 [--check]" >&2
    exit 1
fi

package_prefix="io.github.kotlinmania.msteams"
test_package_prefix="io.github.kotlinmania.msteams.apps"
source_root="$root/tmp/teams.py-2.2.1/packages/apps/src/microsoft_teams"
api_source_root="$root/../kmpy-msteams-api/tmp/teams.py-2.2.1/packages/api/src/microsoft_teams"
common_source_root="$root/../kmpy-msteams-common/tmp/teams.py-2.2.1/packages/common/src/microsoft_teams"
cards_source_root="$root/../kmpy-msteams-cards/tmp/teams.py-2.2.1/packages/cards/src/microsoft_teams"
pyjwt_source_root="$root/../kmpy-pyjwt/tmp/pyjwt-2.15.1/jwt"
test_root="$root/tmp/teams.py-2.2.1/packages/apps/tests"
output_root="$root/src/common/commonTest/kotlin"
provenance_prefix="upstream-python-test: teams.py v2.2.1 packages/apps/tests/"

tests=(
    "test_files_errors.py"
)

mkdir -p "$root/build"
scratch=$(mktemp -d "$root/build/regenerate-python-tests.XXXXXXXX")
trap 'rm -rf -- "$scratch"' EXIT

"$cli" translate-tests \
    --package-prefix "$package_prefix" \
    --test-package-prefix "$test_package_prefix" \
    --source-root "$source_root" \
    --external-root "microsoft_teams:io.github.kotlinmania.msteams=$api_source_root" \
    --external-root "microsoft_teams:io.github.kotlinmania.msteams=$common_source_root" \
    --external-root "microsoft_teams:io.github.kotlinmania.msteams=$cards_source_root" \
    --external-root "jwt:io.github.kotlinmania.pyjwt=$pyjwt_source_root" \
    --test-root "$test_root" \
    --output-root "$scratch" \
    --provenance-prefix "$provenance_prefix" \
    "${tests[@]}"

while IFS= read -r -d '' generated; do
    rel="${generated#"$scratch"/}"
    tracked="$output_root/$rel"
    if [[ "$check_only" == true ]]; then
        if [[ ! -f "$tracked" ]]; then
            echo "Missing generated test file: $tracked" >&2
            exit 1
        fi
        diff -u "$tracked" "$generated"
    else
        mkdir -p -- "$(dirname -- "$tracked")"
        mv -f -- "$generated" "$tracked"
    fi
done < <(find "$scratch" -type f -name '*.kt' -print0)
