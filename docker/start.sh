#!/bin/bash
# ============================================================
#  Lili AI Knowledge Base — 一键启动脚本
#  用途:  启动 docker-compose.yml 中定义的所有基础设施服务
#  使用:  bash start.sh
#  说明:  日常启停使用本脚本；首次部署请先执行 init-once.sh
# ============================================================

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$SCRIPT_DIR"

# ---------- 颜色定义 ----------
RED='\033[0;31m'; GREEN='\033[0;32m'; YELLOW='\033[1;33m'
CYAN='\033[0;36m'; BOLD='\033[1m'; NC='\033[0m'

log_info()  { echo -e "${CYAN}[INFO]${NC}  $*"; }
log_ok()    { echo -e "${GREEN}[OK]${NC}    $*"; }
log_warn()  { echo -e "${YELLOW}[WARN]${NC}  $*"; }
log_error() { echo -e "${RED}[ERROR]${NC} $*"; }

echo ""
echo -e "${BOLD}============================================================${NC}"
echo -e "${BOLD}  Lili AI Knowledge Base — 一键启动                          ${NC}"
echo -e "${BOLD}============================================================${NC}"
echo ""

# ---------- 0. 前置检查 ----------
log_info "前置环境检查..."

if ! command -v docker &>/dev/null; then
    log_error "Docker 未安装或不在 PATH 中"
    exit 1
fi

if ! docker info &>/dev/null 2>&1; then
    log_error "Docker 引擎未运行！请先启动 Docker Desktop / Docker Engine"
    exit 1
fi

# 加载 .env（compose 自动读取，但健康检查命令需要显式读取）
if [ -f .env ]; then
    set -a; source .env; set +a
fi
log_ok "Docker 引擎运行中"

if [ ! -f .env ]; then
    log_warn ".env 不存在，从 .env.example 复制..."
    cp .env.example .env
    log_warn "请编辑 .env 填入实际配置（尤其是 DEEPSEEK_API_KEY）后重新运行"
    exit 1
fi
log_ok ".env 配置文件已存在"

# Nacos 出厂默认口令警告（生产环境务必修改控制台密码并同步 .env）
if [ "${NACOS_PASSWORD:-}" = "nacos" ]; then
    log_warn "Nacos 仍在使用出厂默认口令 nacos/nacos —— 生产环境请在 Nacos 控制台修改并同步 .env 的 NACOS_PASSWORD"
fi

# GPU 可选检查
if nvidia-smi &>/dev/null 2>&1; then
    GPU_NAME=$(nvidia-smi --query-gpu=name --format=csv,noheader 2>/dev/null | head -1)
    VRAM_TOTAL=$(nvidia-smi --query-gpu=memory.total --format=csv,noheader,nounits 2>/dev/null | head -1)
    VRAM_GB=$((VRAM_TOTAL / 1024 / 1024))
    log_ok "GPU: $GPU_NAME (${VRAM_GB}GB VRAM) — TEI 服务将启动"
else
    log_warn "未检测到 NVIDIA GPU — TEI (Embedding/Reranker) 容器将跳过"
fi

echo ""

# ---------- 1. 启动所有服务 ----------
log_info "正在启动所有基础设施服务..."
echo ""

docker compose up -d

# ---------- 2. 等待关键服务就绪 ----------
echo ""
log_info "等待关键服务就绪..."

# PostgreSQL
log_info "  等待 PostgreSQL..."
for i in $(seq 1 30); do
    if docker exec lili-postgres pg_isready -U "${POSTGRES_USER:-lili}" -d "${POSTGRES_DB:-lili_db}" &>/dev/null 2>&1; then
        log_ok "PostgreSQL 已就绪"
        break
    fi
    [ $i -eq 30 ] && log_warn "PostgreSQL 等待超时（请手动检查: docker logs lili-postgres）"
    sleep 2
done

# Redis
log_info "  等待 Redis..."
for i in $(seq 1 15); do
    if redis-cli -h localhost -p "${REDIS_PORT:-6379}" -a "$REDIS_PASSWORD" ping &>/dev/null 2>&1 | grep -q PONG; then
        log_ok "Redis 已就绪 (PONG)"
        break
    fi
    [ $i -eq 15 ] && log_warn "Redis 等待超时"
    sleep 2
done

# Elasticsearch
log_info "  等待 Elasticsearch..."
for i in $(seq 1 40); do
    ES_STATUS=$(curl -sf "http://localhost:${ES_PORT:-9200}/_cluster/health" 2>/dev/null | grep -o '"status":"[^"]*"')
    if [[ "$ES_STATUS" == *'"status":"green"'* || "$ES_STATUS" == *'"status":"yellow"'* ]]; then
        log_ok "Elasticsearch 已就绪 ($ES_STATUS)"
        break
    fi
    [ $i -eq 40 ] && log_warn "Elasticsearch 等待超时（可能仍在初始化分片）"
    sleep 3
done

# Milvus
log_info "  等待 Milvus..."
for i in $(seq 1 30); do
    if curl -sf "http://localhost:${MILVUS_METRICS_PORT:-9091}/healthz" &>/dev/null 2>&1; then
        log_ok "Milvus 已就绪"
        break
    fi
    [ $i -eq 30 ] && log_warn "Milvus 等待超时"
    sleep 3
done

# Nacos
log_info "  等待 Nacos..."
for i in $(seq 1 20); do
    NACOS_HEALTH=$(curl -sf "http://localhost:${NACOS_PORT:-8848}/nacos/v1/console/health/liveness" 2>/dev/null)
    if [[ "$NACOS_HEALTH" == *"true"* ]]; then
        log_ok "Nacos 已就绪"
        break
    fi
    [ $i -eq 20 ] && log_warn "Nacos 可能还在初始化 Derby 数据库"
    sleep 3
done

# 将 Nacos 服务端管理员密码对齐到 .env 的 NACOS_PASSWORD，
# 保证「服务端密码 == 客户端凭证」一致，避免微服务注册报 user not found。
if [ -x "./nacos/init-config/set-nacos-password.sh" ]; then
    bash ./nacos/init-config/set-nacos-password.sh || log_warn "Nacos 密码对齐失败，请检查 Nacos 状态"
fi

# TEI (GPU only)
if nvidia-smi &>/dev/null 2>&1; then
    log_info "  等待 TEI Embedding (bge-m3)..."
    for i in $(seq 1 60); do
        if curl -sf "http://localhost:${TEI_EMBEDDING_PORT:-8081}/info" &>/dev/null 2>&1; then
            MODEL=$(curl -sf "http://localhost:${TEI_EMBEDDING_PORT:-8081}/info" 2>/dev/null | python3 -c "import sys,json;print(json.load(sys.stdin).get('model_id','?'))" 2>/dev/null || echo "?")
            log_ok "TEI Embedding 已就绪 — 模型: $MODEL"
            break
        fi
        [ $i -eq 60 ] && log_warn "TEI Embedding 等待超时（模型可能仍在加载中，查看: docker logs lili-tei-embedding）"
        sleep 5
    done

    log_info "  等待 TEI Reranker (bge-reranker-v2-m3)..."
    for i in $(seq 1 60); do
        if curl -sf "http://localhost:${TEI_RERANKER_PORT:-8082}/info" &>/dev/null 2>&1; then
            MODEL=$(curl -sf "http://localhost:${TEI_RERANKER_PORT:-8082}/info" 2>/dev/null | python3 -c "import sys,json;print(json.load(sys.stdin).get('model_id','?'))" 2>/dev/null || echo "?")
            log_ok "TEI Reranker 已就绪 — 模型: $MODEL"
            break
        fi
        [ $i -eq 60 ] && log_warn "TEI Reranker 等待超时（查看: docker logs lili-tei-reranker）"
        sleep 5
    done
fi

# RabbitMQ
log_info "  等待 RabbitMQ..."
for i in $(seq 1 15); do
    if curl -sf -u "${RABBITMQ_USER:-lili}:$RABBITMQ_PASSWORD" "http://localhost:${RABBITMQ_MGMT_PORT:-15672}/api/overview" &>/dev/null 2>&1; then
        log_ok "RabbitMQ 已就绪"
        break
    fi
    [ $i -eq 15 ] && log_warn "RabbitMQ 等待超时"
    sleep 2
done

# Prometheus
if curl -sf "http://localhost:${PROMETHEUS_PORT:-9090}/-/healthy" &>/dev/null 2>&1 | grep -q "Prometheus is Healthy"; then
    log_ok "Prometheus 已就绪"
else
    log_warn "Prometheus 可能尚未就绪"
fi

# Grafana
GRAFANA_CODE=$(curl -sf -o /dev/null -w "%{http_code}" "http://localhost:${GRAFANA_PORT:-3000}" 2>/dev/null)
if [[ "$GRAFANA_CODE" == "200" || "$GRAFANA_CODE" == "302" ]]; then
    log_ok "Grafana 已就绪 (HTTP $GRAFANA_CODE)"
else
    log_warn "Grafana 可能尚未就绪"
fi

echo ""

# ---------- 3. 输出状态摘要 ----------
log_info "========== 服务状态 =========="
docker compose ps --format "table {{.Name}}\t{{.Status}}\t{{.Ports}}" 2>/dev/null || docker compose ps

echo ""
echo -e "${BOLD}========== 访问地址 ==========${NC}"
printf "${CYAN}%-22s %-28s %s${NC}\n" "服务" "地址" "说明"
echo "---------------------------------------------------------------------------------------"
printf "%-22s %-28s %s\n" "前端应用"           "http://localhost"              "主入口 (通过 Nginx)"
printf "%-22s %-28s %s\n" "Nacos 控制台"       "http://localhost:8848/nacos"   "注册中心 / 配置中心"
printf "%-22s %-28s %s\n" "Grafana 监控"       "http://localhost:3000"         "监控看板"
printf "%-22s %-28s %s\n" "RabbitMQ 管理"      "http://localhost:15672"        "消息队列面板"
printf "%-22s %-28s %s\n" "MinIO 控制台"       "http://localhost:9001"         "对象存储"
printf "%-22s %-28s %s\n" "Kibana"             "http://localhost:5601"         "ES 可视化"
printf "%-22s %-28s %s\n" "Prometheus"         "http://localhost:9090"         "指标采集"
printf "%-22s %-28s %s\n" "Milvus WebUI"       "http://localhost:9091/webui/"  "向量库管理"
printf "%-22s %-28s %s\n" "TEI Embedding API"  "http://localhost:8081"         "bge-m3 向量嵌入"
printf "%-22s %-28s %s\n" "TEI Reranker API"  "http://localhost:8082"         "bge-reranker 重排"
echo ""
echo -e "${YELLOW}默认账号密码:${NC}"
echo "  前端管理员:     见 .env / 部署文档（首次登录后立即修改）"
echo "  Nacos:          ${NACOS_USERNAME:-nacos} / ${NACOS_PASSWORD:-nacos}"
echo "  Grafana:        admin / \$GRAFANA_PASSWORD（见 .env）"
echo "  RabbitMQ:       ${RABBITMQ_USER:-lili} / \$RABBITMQ_PASSWORD（见 .env）"
echo "  MinIO:          ${APP_MINIO_ROOT_USER:-lili_minio} / ${APP_MINIO_ROOT_PASSWORD:-***}"
echo ""
echo -e "${GREEN}所有服务已启动完成！${NC}"
echo "  查看日志:  docker compose logs -f <service-name>"
echo "  停止服务:  bash stop.sh"
echo ""
