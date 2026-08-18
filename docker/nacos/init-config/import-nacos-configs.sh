#!/bin/bash
# ============================================================
# Lili Nacos 配置导入脚本
# 说明：docker compose up -d nacos 并健康后执行一次即可。
#       把 docker/nacos/init-config/ 下的 YAML 作为 LILI_GROUP 组的配置发布。
# 用法：bash docker/nacos/init-config/import-nacos-configs.sh
# ============================================================
set -euo pipefail

NACOS_HOST="${NACOS_HOST:-http://localhost:8848}"
NACOS_USER="${NACOS_USERNAME:-nacos}"
# 与 Nacos 控制台账号密码一致（来自 .env 的 NACOS_PASSWORD；
# 该密码由 set-nacos-password.sh 在 Nacos 启动后同步到 Nacos 服务端）
NACOS_PASS="${NACOS_PASSWORD:-nacos}"
NACOS_GROUP="${NACOS_GROUP:-LILI_GROUP}"

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m'

log_info()  { echo -e "${GREEN}[INFO]${NC}  $*"; }
log_warn()  { echo -e "${YELLOW}[WARN]${NC}  $*"; }
log_error() { echo -e "${RED}[ERROR]${NC} $*"; }

# 等待 Nacos 管理接口就绪
for i in $(seq 1 30); do
    if curl -sf "${NACOS_HOST}/nacos/v1/console/health/readiness" &>/dev/null; then
        log_info "Nacos 管理接口已就绪"
        break
    fi
    sleep 2
done

for file in "${SCRIPT_DIR}"/*.yaml; do
    [ -e "$file" ] || continue
    data_id="$(basename "$file")"

    # 发布配置：nacos/v1/cs/configs
    # 注意：git-bash 下的 curl 无法用 content@/posix/path 读取文件，
    #       改用命令替换 $(cat "$file") 由 shell 读取内容后再 urlencode。
    #       Nacos 2.x 开启鉴权后，外部 API 需携带 serverIdentity 头（默认 key=value=security），否则 403。
    resp=$(curl -s -X POST "${NACOS_HOST}/nacos/v1/cs/configs" \
        -H "serverIdentity: security" \
        -d "dataId=${data_id}" \
        -d "group=${NACOS_GROUP}" \
        -d "tenant=" \
        -d "type=yaml" \
        --data-urlencode "content=$(cat "$file")" \
        -u "${NACOS_USER}:${NACOS_PASS}")

    if [ "$resp" = "true" ]; then
        log_info "已发布: ${data_id} @ ${NACOS_GROUP}"
    else
        log_error "发布失败: ${data_id}，响应: ${resp}"
        exit 1
    fi
done

log_info "Nacos 配置导入完成"
