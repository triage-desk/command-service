#!/usr/bin/env bash
set -euo pipefail

DEPLOY_DIR="${DEPLOY_DIR:-/home/ubuntu/triage-desk/command-service}"

mkdir -p "${DEPLOY_DIR}"
rsync -av \
    --exclude='.git' \
    --exclude='target' \
    --exclude='.sonar' \
    --exclude='settings.xml' \
    ./ "${DEPLOY_DIR}/"

rm -rf "${DEPLOY_DIR}/.sonar" || true
mkdir -p "${DEPLOY_DIR}/target"
cp target/command-service.jar "${DEPLOY_DIR}/target/"

cd "${DEPLOY_DIR}"
docker compose down
docker compose up -d --build
