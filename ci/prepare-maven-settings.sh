#!/usr/bin/env bash
set -euo pipefail

: "${GITHUB_CREDS_USR:?GITHUB_CREDS_USR is required}"
: "${GITHUB_CREDS_PSW:?GITHUB_CREDS_PSW is required}"

chmod +x ./mvnw

umask 077
cat <<EOF > settings.xml
<settings xmlns="http://maven.apache.org/SETTINGS/1.2.0">
    <servers>
        <server>
            <id>github</id>
            <username>${GITHUB_CREDS_USR}</username>
            <password>${GITHUB_CREDS_PSW}</password>
        </server>
    </servers>
</settings>
EOF
