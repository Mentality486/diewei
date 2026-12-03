#!/usr/bin/env bash
set -uo pipefail
cd /home/wangchong/projects/diewei || exit 1
export npm_config_yes=true
npx --yes @apidevtools/swagger-cli@4 validate docs/04-api/OPENAPI.yaml 2>&1 | tail -n 20
echo "SWAGGER_CLI_EXIT=${PIPESTATUS[0]}"
