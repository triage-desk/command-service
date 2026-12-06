#!/usr/bin/env bash
set -euo pipefail

MVN_ARGS=(package -DskipTests)
if [[ -f settings.xml ]]; then
    MVN_ARGS+=(-s settings.xml)
fi

./mvnw "${MVN_ARGS[@]}"
