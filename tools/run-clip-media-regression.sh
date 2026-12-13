#!/usr/bin/env bash
set -uo pipefail

status=1
for attempt in 1 2; do
    output_dir="clip-media-regression-attempt-${attempt}"
    log_file="${output_dir}/gradle.log"
    mkdir -p "$output_dir"

    echo "::group::Android Clip media-range regression attempt ${attempt}"
    gradle --no-daemon :app:connectedDebugAndroidTest --stacktrace --console=plain >"$log_file" 2>&1
    status=$?
    tail -n 250 "$log_file"

    for report_dir in \
        app/build/outputs/androidTest-results/connected \
        app/build/reports/androidTests/connected; do
        if [[ -d "$report_dir" ]]; then
            report_name="${report_dir//\//_}"
            cp -R "$report_dir" "$output_dir/$report_name"
        fi
    done
    echo "::endgroup::"

    if [[ "$status" -eq 0 ]]; then
        echo "Selected-range Android regression passed on attempt ${attempt}."
        exit 0
    fi

    if [[ "$attempt" -eq 1 ]]; then
        echo "::warning::Selected-range Android regression failed on attempt 1 (exit ${status}); retrying once."
    fi
done

exit "$status"
