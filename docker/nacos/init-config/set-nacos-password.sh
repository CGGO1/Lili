#!/bin/bash
# ============================================================
# Lili Nacos — 将服务端管理员密码对齐到 .env 的 NACOS_PASSWORD
# ------------------------------------------------------------
# 背景：
#   docker-compose 启动的 Nacos 启用鉴权(NACOS_AUTH_ENABLE=true)时，
#   若数据卷是全新的，Nacos 不会自动创建 nacos 管理员账号；而本项目所有
#   微服务、配置导入脚本、.env 都按 NACOS_PASSWORD（即 .env 中设置的强口令）连接 Nacos。
#   若服务端账号缺失或密码不符，客户端注册会报：
#     com.alibaba.nacos.api.exception.NacosException: user not found!
# 本脚本在 Nacos 健康后，保证存在 nacos 管理员且密码 == NACOS_PASSWORD：
#   - 能登 nacos/nacos        → 改密为目标值
#   - 已能用目标值登录         → 跳过（幂等）
#   - 两种都登不上(全新卷)     → 用首次初始化接口创建 nacos/目标值
#
# 幂等：可重复执行，无副作用。
# 用法：bash docker/nacos/init-config/set-nacos-password.sh
# 前置：调用方需先 source .env（start.sh / init-once.sh 已做），
#       或直接传入环境变量 NACOS_PASSWORD。
# ============================================================
set -euo pipefail

NACOS_HOST="${NACOS_HOST:-http://localhost:8848}"
NACOS_USER="${NACOS_USERNAME:-nacos}"
# 目标密码：来自 .env 的 NACOS_PASSWORD（start.sh / init-once.sh 已 source）
TARGET_PASS="${NACOS_PASSWORD:-nacos}"
# 出厂默认密码，用于首次探测「当前密码」到底是什么
DEFAULT_PASS="nacos"

RED='\033[0;31m'; GREEN='\033[0;32m'; YELLOW='\033[1;33m'; NC='\033[0m'
log_info()  { echo -e "${GREEN}[INFO]${NC}  $*"; }
log_warn()  { echo -e "${YELLOW}[WARN]${NC}  $*"; }
log_error() { echo -e "${RED}[ERROR]${NC} $*"; }

# ---------- 等待 Nacos 管理接口就绪 ----------
for i in $(seq 1 30); do
    if curl -sf "${NACOS_HOST}/nacos/v1/console/health/readiness" &>/dev/null; then
        log_info "Nacos 管理接口已就绪"
        break
    fi
    [ "$i" -eq 30 ] && { log_error "等待 Nacos 就绪超时"; exit 1; }
    sleep 2
done

# ---------- 用指定密码登录，成功则回显 accessToken ----------
nacos_login() {
    local user="$1" pass="$2"
    curl -s -X POST "${NACOS_HOST}/nacos/v1/auth/login" \
        --data-urlencode "username=${user}" \
        --data-urlencode "password=${pass}" \
        | sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p'
}

# ---------- 步骤1：探测当前可登录的密码 ----------
TOKEN="$(nacos_login "$NACOS_USER" "$DEFAULT_PASS")"
CUR="$DEFAULT_PASS"

if [ -z "$TOKEN" ]; then
    TOKEN="$(nacos_login "$NACOS_USER" "$TARGET_PASS")"
    CUR="$TARGET_PASS"
fi

# ---------- 步骤2：能登录 → 改密（若不同） ----------
if [ -n "$TOKEN" ]; then
    if [ "$CUR" = "$TARGET_PASS" ]; then
        log_info "Nacos 密码已是指定值，无需修改。"
        exit 0
    fi
    log_info "正在将 Nacos 管理员(${NACOS_USER})密码改为目标值..."
    RESP=$(curl -s -X PUT "${NACOS_HOST}/nacos/v1/auth/users" \
        --data-urlencode "username=${NACOS_USER}" \
        --data-urlencode "oldPassword=${CUR}" \
        --data-urlencode "newPassword=${TARGET_PASS}" \
        -d "accessToken=${TOKEN}")
    if [ "$RESP" = "true" ]; then
        log_ok "Nacos 管理员密码已更新为 .env 的 NACOS_PASSWORD (${NACOS_USER} / ${TARGET_PASS})"
    else
        log_error "修改 Nacos 密码失败，响应: ${RESP}"
        exit 1
    fi
    exit 0
fi

# ---------- 步骤3：两种密码都登不上 → 全新卷，尝试首次初始化管理员 ----------
log_info "无法通过现有密码登录，尝试首次初始化 Nacos 管理员账号..."
RESP=$(curl -s -X POST "${NACOS_HOST}/nacos/v1/auth/users/admin" \
    --data-urlencode "username=${NACOS_USER}" \
    --data-urlencode "password=${TARGET_PASS}")

if echo "$RESP" | grep -q '"username"'; then
    log_ok "已初始化 Nacos 管理员(${NACOS_USER} / ${TARGET_PASS})"
    exit 0
fi

if echo "$RESP" | grep -q "have admin user"; then
    log_error "Nacos 已存在管理员账号，但现有密码均无法登录，请先在 Nacos 控制台重置密码后再运行本脚本。"
    exit 1
fi

log_error "初始化 Nacos 管理员失败，响应: ${RESP}"
exit 1
