#!/usr/bin/env bash
# 生成自签 TLS 证书，用于无域名/无 Let's Encrypt 时先跑通 HTTPS 链路（阶段 8 演示/内网）。
# 生产请改用 certbot 申请真实证书，把 fullchain.pem/privkey.pem 放到同一目录。
# 用法：bash database/scripts/deploy/gen-selfsigned.sh [域名，默认 localhost]
set -euo pipefail
cd "$(dirname "$0")/../../../docker" || exit 1
DOMAIN="${1:-localhost}"
mkdir -p certs
openssl req -x509 -nodes -newkey rsa:2048 -days 365 \
  -keyout certs/privkey.pem -out certs/fullchain.pem \
  -subj "/CN=${DOMAIN}" \
  -addext "subjectAltName=DNS:${DOMAIN},DNS:localhost,IP:127.0.0.1"
chmod 600 certs/privkey.pem
echo "自签证书已生成：docker/certs/fullchain.pem, privkey.pem (CN=${DOMAIN})"
