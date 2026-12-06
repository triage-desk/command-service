#!/usr/bin/env bash
set -euo pipefail

if [[ -n "${SONAR_USER_HOME:-}" ]]; then
    rm -rf "${SONAR_USER_HOME}/cache" || true
fi

MVN_ARGS=(
    org.sonarsource.scanner.maven:sonar-maven-plugin:sonar
    -Dsonar.projectKey=triage-desk-command-service
)
if [[ -f settings.xml ]]; then
    MVN_ARGS+=(-s settings.xml)
fi

./mvnw "${MVN_ARGS[@]}"
