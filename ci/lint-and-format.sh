#!/usr/bin/env bash
set -euo pipefail

chmod +x ./mvnw

MVN_ARGS=(spotless:check checkstyle:check)
if [[ -f settings.xml ]]; then
    MVN_ARGS+=(-s settings.xml)
fi

./mvnw "${MVN_ARGS[@]}"
