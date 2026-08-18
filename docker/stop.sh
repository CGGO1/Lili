#!/bin/bash
# ============================================================
#  Lili AI Knowledge Base — 一键停止脚本
#  用途:  停止 docker-compose.yml 中定义的所有基础设施服务
#  使用:  bash stop.sh
#  说明:  数据卷保留，下次 start.sh 可快速恢复。
#         如需彻底清理（含数据），使用:  bash stop.sh --purge
# ============================================================

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$SCRIPT_DIR"

RED='\033[0;31m'; GREEN='\033[0;32m'; YELLOW='\033[1;33m'
CYAN='\033[0;36m'; BOLD='\033[1m'; NC='\033[0m'

log_info()  { echo -e "${CYAN}[INFO]${NC}  $*"; }
log_ok()    { echo -e "${GREEN}[OK]${NC}    $*"; }
log_warn()  { echo -e "${YELLOW}[WARN]${NC}  $*"; }
log_error() { echo -e "${RED}[ERROR]${NC} $*"; }

echo ""
echo -e "${BOLD}============================================================${NC}"
echo -e "${BOLD}  Lili AI Knowledge Base — 一键停止                          ${NC}"
echo -e "${BOLD}============================================================${NC}"
echo ""

# ---------- 前置检查 ----------
if ! command -v docker &>/dev/null; then
    log_error "Docker 未安装或不在 PATH 中"
    exit 1
fi

if ! docker compose ps &>/dev/null 2>&1; then
    log_warn "没有运行中的容器，无需停止"
    exit 0
fi

# ---------- 显示当前状态 ----------
log_info "当前运行的容器:"
docker compose ps --format "table {{.Name}}\t{{.Status}}" 2>/dev/null || true
echo ""

# ---------- 判断是否彻底清理 ----------
PURGE_DATA=false
if [[ "${1:-}" == "--purge" || "${1:-}" == "-p" ]]; then
    PURGE_DATA=true
    log_warn "⚠️  将执行彻底清理：删除全部容器 + 数据卷 + 网络！此操作不可逆！"
    echo ""
    read -rp "确认要删除所有数据吗？(输入 YES 确认): " CONFIRM
    if [[ "$CONFIRM" != "YES" ]]; then
        log_info "已取消操作"
        exit 0
    fi
fi

# ---------- 执行停止 ----------
if [ "$PURGE_DATA" = true ]; then
    log_info "正在停止并移除所有容器、网络和数据卷..."
    docker compose down -v --remove-orphans
    echo ""
    log_ok "已彻底清理。数据已全部删除。"
    log_info "重新部署请执行:  bash init-once.sh"
else
    log_info "正在停止所有容器（数据卷保留）..."
    docker compose down --remove-orphans
    echo ""
    log_ok "所有服务已停止。数据卷保留完好。"
    log_info "重新启动:  bash start.sh"
    log_info "彻底清理(含数据):  bash stop.sh --purge"
fi

echo ""

# ---------- 资源释放摘要 ----------
log_info "资源占用摘要:"
docker system df 2>/dev/null || true
echo ""
