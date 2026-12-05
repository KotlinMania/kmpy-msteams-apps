#!/usr/bin/env bash
set -euo pipefail
root=$(cd -- "$(dirname -- "$0")/.." && pwd)
cli=${PYTHON_KOTLIN_ANTLR:-"$root/../python-kotlin-antlr/build/local-python-proof/python-kotlin-antlr.kexe"}
source_root="$root/tmp/teams.py-2.2.1/packages/apps/src/microsoft_teams"
api_source_root="$root/../kmpy-msteams-api/tmp/teams.py-2.2.1/packages/api/src/microsoft_teams"
common_source_root="$root/../kmpy-msteams-common/tmp/teams.py-2.2.1/packages/common/src/microsoft_teams"
cards_source_root="$root/../kmpy-msteams-cards/tmp/teams.py-2.2.1/packages/cards/src/microsoft_teams"
pyjwt_source_root="$root/../kmpy-pyjwt/tmp/pyjwt-2.15.1/jwt"
output_root="$root/src/common/commonMain/kotlin"
provenance_prefix="upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/"
modules=(
    apps/activity_send.py
    apps/contexts/client_context.py
    apps/contexts/function_context.py
    apps/diagnostics/_constants.py
    apps/diagnostics/_helpers.py
    apps/diagnostics/_telemetry.py
    apps/events/base.py
    apps/events/types.py
    apps/files/errors.py
    apps/files/graph_share.py
    apps/files/inline_image.py
    apps/files/types.py
    apps/http/adapter.py
    apps/oauth_connection.py
    apps/oauth_pending_local.py
    apps/oauth_state.py
    apps/options.py
    apps/plan.py
    apps/plugins/plugin_activity_event.py
    apps/plugins/plugin_activity_response_event.py
    apps/plugins/plugin_activity_sent_event.py
    apps/plugins/plugin_base.py
    apps/plugins/plugin_error_event.py
    apps/plugins/plugin_start_event.py
    apps/plugins/streamer.py
    apps/routing/activity_route_configs.py
    apps/socket_mode/envelope.py
    apps/socket_mode/negotiate.py
    apps/socket_mode/signalr.py
    apps/socket_mode/types.py
    apps/state/container.py
    apps/state/loader.py
    apps/state/options.py
    apps/state/turn_state.py
    apps/utils/activity_utils.py
    apps/utils/html_widget.py
    apps/utils/retry.py
    apps/utils/thread.py
)
module=
check=false
while (($#)); do
    case $1 in
        --check) check=true; shift ;;
        --module)
            if [[ -z ${2:-} ]]; then
                echo 'Usage: regenerate-python.sh [--check] [--module <Python module>]' >&2
                exit 2
            fi
            found=false
            for m in "${modules[@]}"; do
                if [[ $m == "$2" ]]; then found=true; break; fi
            done
            $found || { echo "Unknown microsoft-teams-apps module: $2" >&2; exit 2; }
            module=$2; shift 2 ;;
        *) echo 'Usage: regenerate-python.sh [--check] [--module <Python module>]' >&2; exit 2 ;;
    esac
done
if (("${#modules[@]}" == 0)); then
    echo "No modules configured in regenerate-python.sh yet." >&2
    exit 0
fi
mkdir -p "$root/build"
scratch=$(mktemp -d "$root/build/regenerate-python.XXXXXXXX")
trap 'rm -rf -- "$scratch"' EXIT
"$cli" plan-modules io.github.kotlinmania.msteams "${modules[@]}" > "$scratch/layout"
selected_outputs=()
while IFS=$'\t' read -r input package output kind; do
    [[ "$kind" == source ]] || { echo "Stub emission is not supported: $input" >&2; exit 2; }
    mkdir -p "$scratch/${output%/*}"
    if [[ -z $module || $module == "$input" ]]; then
        selected_outputs+=("$input"$'\t'"$output")
    fi
done < "$scratch/layout"
(("${#selected_outputs[@]}" > 0))
"$cli" translate-batch \
    --package-prefix io.github.kotlinmania.msteams \
    --source-root "$source_root" \
    --external-root "microsoft_teams:io.github.kotlinmania.msteams=$api_source_root" \
    --external-root "microsoft_teams:io.github.kotlinmania.msteams=$common_source_root" \
    --external-root "microsoft_teams:io.github.kotlinmania.msteams=$cards_source_root" \
    --external-root "jwt:io.github.kotlinmania.pyjwt=$pyjwt_source_root" \
    --output-root "$scratch" \
    --provenance-prefix "$provenance_prefix" \
    "${modules[@]}"
for entry in "${selected_outputs[@]}"; do
    input=${entry%%$'\t'*}
    output=${entry#*$'\t'}
    dest="$output_root/$output"
    provenance="// $provenance_prefix$input"
    if [[ -e $dest || -L $dest ]]; then
        if [[ ! -f $dest || -L $dest ]] || [[ $(head -n 1 -- "$dest") != "$provenance" ]]; then
            echo "Refusing to replace a file without matching provenance: $dest" >&2
            exit 2
        fi
    fi
    if $check; then
        cmp "$scratch/$output" "$dest"
    else
        mkdir -p "$output_root/${output%/*}"
        mv -f -- "$scratch/$output" "$dest"
    fi
done
