#!/bin/bash
# ============================================================
#  Lili AI Knowledge Base — 首次初始化脚本
#  用途: docker compose up -d 之后执行一次
#  内容: 构建 ES+IK 镜像 / 下载模型权重 / 验证服务
#
#  使用:  bash init-once.sh
# ============================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$SCRIPT_DIR"

RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
CYAN='\033[0;36m'
NC='\033[0m'

log_info()    { echo -e "${CYAN}[INFO]${NC}  $*"; }
log_ok()      { echo -e "${GREEN}[OK]${NC}    $*"; }
log_warn()    { echo -e "${YELLOW}[WARN]${NC}  $*"; }
log_error()   { echo -e "${RED}[ERROR]${NC} $*"; }

# ---------- 0. 前置检查 ----------
log_info "========== 前置环境检查 =========="

if ! command -v docker &>/dev/null; then
    log_error "Docker 未安装或不在 PATH 中"
    exit 1
fi

if ! docker info &>/dev/null 2>&1; then
    log_error "Docker 引擎未运行！请先启动 Docker Desktop"
    exit 1
fi
log_ok "Docker 引擎运行中"

if [ ! -f .env ]; then
    log_warn ".env 文件不存在，从 .env.example 复制..."
    cp .env.example .env
    log_warn "请编辑 .env 填入实际配置（尤其是 ZHIPU_API_KEY）"
else
    log_ok ".env 配置文件已存在"
fi

# Nacos 出厂默认口令警告（生产环境务必修改控制台密码并同步 .env）
if [ "${NACOS_PASSWORD:-}" = "nacos" ]; then
    log_warn "Nacos 仍在使用出厂默认口令 nacos/nacos —— 生产环境请在 Nacos 控制台修改并同步 .env 的 NACOS_PASSWORD"
fi

# 加载 .env 供后续健康检查命令使用
set -a; source .env; set +a

# GPU 检查
if nvidia-smi &>/dev/null 2>&1; then
    GPU_NAME=$(nvidia-smi --query-gpu=name --format=csv,noheader 2>/dev/null | head -1)
    VRAM_TOTAL=$(nvidia-smi --query-gpu=memory.total --format=csv,noheader,nounits 2>/dev/null | head -1)
    VRAM_GB=$((VRAM_TOTAL / 1024 / 1024))
    log_ok "GPU: $GPU_NAME (${VRAM_GB}GB VRAM)"
else
    log_warn "未检测到 NVIDIA GPU — TEI 容器将无法启动（需 GPU 加速 embedding/reranker）"
fi

echo ""

# ---------- 1. 构建 Elasticsearch + IK 镜像 ----------
log_info "========== 1/5 构建 ES + IK 分词器镜像 =========="
if docker image inspect lili-es-ik:8.17.0 &>/dev/null 2>&1; then
    log_ok "ES+IK 镜像已存在，跳过构建"
else
    log_info "正在构建 lili-es-ik:8.17.0 (含 IK 中文分词器)..."
    docker build -t lili-es-ik:8.17.0 -f es/Dockerfile .
    if [ $? -eq 0 ]; then
        log_ok "ES+IK 镜像构建成功"
        # 提醒用户更新 compose 中的镜像名
        sed -i 's|image: elasticsearch:8.17.0|image: lili-es-ik:8.17.0|' docker-compose.yml 2>/dev/null || true
    else
        log_error "ES+IK 镜像构建失败！检查网络连接后重试"
        exit 1
    fi
fi

echo ""

# ---------- 2. 启动基础服务 ----------
log_info "========== 2/5 启动基础设施服务 =========="
log_info "启动 PostgreSQL, Redis, RabbitMQ..."
# 应用文件已改为宿主机本地磁盘，无需对象存储容器
docker compose up -d postgresql redis rabbitmq

log_info "等待 PostgreSQL 就绪..."
for i in $(seq 1 30); do
    if docker exec lili-postgres pg_isready -U "${POSTGRES_USER:-lili}" -d "${POSTGRES_DB:-lili_db}" &>/dev/null 2>&1; then
        log_ok "PostgreSQL 已就绪"
        break
    fi
    sleep 2
done

log_info "启动 Elasticsearch..."
docker compose up -d elasticsearch kibana

log_info "等待 Elasticsearch 就绪..."
for i in $(seq 1 60); do
    ES_STATUS=$(curl -sf http://localhost:9200/_cluster/health 2>/dev/null | grep -o '"status":"[^"]*"')
    if [[ "$ES_STATUS" == *'"status":"green"'* || "$ES_STATUS" == *'"status":"yellow"'* ]]; then
        log_ok "Elasticsearch 已就绪 ($ES_STATUS)"
        break
    fi
    sleep 3
done

log_info "启动 Milvus（etcd + 本地磁盘存储，无对象存储）..."
docker compose up -d etcd milvus-standalone

log_info "等待 Milvus 就绪..."
for i in $(seq 1 40); do
    if curl -sf http://localhost:9091/healthz &>/dev/null 2>&1; then
        log_ok "Milvus 已就绪"
        break
    fi
    sleep 3
done

log_info "启动 Nacos..."
docker compose up -d nacos

log_info "启动监控栈..."
docker compose up -d prometheus grafana nginx

log_info "启动 Neo4j 知识图谱..."
docker compose up -d neo4j

log_info "等待 Neo4j 就绪..."
for i in $(seq 1 40); do
    if curl -sf http://localhost:7474 &>/dev/null 2>&1; then
        log_ok "Neo4j 已就绪 (HTTP 7474 / Bolt 7687)"
        break
    fi
    sleep 3
done

echo ""

# ---------- 3. 启动 AI 推理服务 ----------
log_info "========== 3/5 启动 Embedding / Reranker 模型 =========="

# 预检查：TEI 已改为读取卷内本地模型（见 docker-compose.yml MODEL_ID=/data/bge-*），
# 不再联网下载。若权重缺失，启动会立即失败并无限重启（restart: unless-stopped），
# 表现为「等待服务加载模型」永不结束。这里先拦截，给出明确指引。
# 注意：compose 会给卷名加项目前缀，实际卷名通常是 <目录名>_teidata
TEI_VOL="${COMPOSE_PROJECT_NAME:-$(basename "$(pwd)")}_teidata"
docker volume inspect "$TEI_VOL" &>/dev/null || TEI_VOL="teidata"
if ! docker run --rm -v "$TEI_VOL:/data" redis:7.4-alpine sh -c '[ -s /data/bge-m3/pytorch_model.bin ] && [ -s /data/bge-reranker-v2-m3/model.safetensors ]' 2>/dev/null; then
    log_error "未检测到本地模型权重（teidata 卷内 bge-m3 / bge-reranker-v2-m3）"
    log_warn "请先执行以下命令预下载模型（国内走 ModelScope，约 8 MB/s）："
    log_warn "    bash docker/download-models.sh"
    log_warn "完成后再重新运行本脚本。"
    exit 1
fi
log_ok "本地模型权重已就绪，跳过联网下载"

docker compose up -d tei-embedding tei-reranker

# 等待助手函数：超时即报错并继续，避免「假死」式静默等待
wait_for_tei() {
    local name="$1" port="$2" desc="$3"
    log_info "等待 $desc 服务就绪 (localhost:$port)..."
    for i in $(seq 1 120); do
        if curl -sf "http://localhost:$port/info" &>/dev/null 2>&1; then
            local MODEL
            MODEL=$(curl -sf "http://localhost:$port/info" 2>/dev/null \
                | python3 -c "import sys,json;print(json.load(sys.stdin).get('model_id','?'))" 2>/dev/null || echo "?")
            log_ok "$desc 就绪 — 模型: $MODEL"
            return 0
        fi
        # 每隔 10 次打印一次容器健康状态，便于排查崩溃/重启
        if [ $((i % 10)) -eq 0 ]; then
            local st
            st=$(docker inspect -f '{{.State.Health.Status}} / 重启 {{.RestartCount}} 次' "$name" 2>/dev/null || echo "未知")
            log_warn "  仍在等待（$((i*5))s）— 容器状态: $st"
        fi
        sleep 5
    done
    log_error "$desc 等待超时（10 分钟）— 请查看容器日志: docker logs $name"
    return 1
}

wait_for_tei lili-tei-embedding 8081 "Embedding"
wait_for_tei lili-tei-reranker  8082 "Reranker"

echo ""

# ---------- 4. 功能验证 ----------
log_info "========== 4/5 功能验证 =========="

# PostgreSQL
PG_TEST=$(docker exec lili-postgres psql -U "${POSTGRES_USER:-lili}" -d "${POSTGRES_DB:-lili_db}" -tAc "SELECT version();" 2>/dev/null | head -c 50)
[[ -n "$PG_TEST" ]] && log_ok "PostgreSQL: $PG_TEST..." || log_error "PostgreSQL 连接失败"

# Redis（Windows/Git Bash 可能没有宿主机 redis-cli，直接进容器里执行）
REDIS_TEST=$(docker exec lili-redis redis-cli -a "$REDIS_PASSWORD" ping 2>/dev/null) || REDIS_TEST=""
[[ "$REDIS_TEST" == "PONG" ]] && log_ok "Redis: PONG" || log_error "Redis 连接失败"

# Milvus
MILVUS_VER=$(curl -sf http://localhost:9091/healthz 2>/dev/null) || MILVUS_VER=""
[[ "$MILVUS_VER" == "OK" ]] && log_ok "Milvus: OK" || log_error "Milvus 未响应"

# Elasticsearch + IK
IK_TEST=$(curl -sf -X POST http://localhost:9200/_analyze \
    -H 'Content-Type: application/json' \
    -d '{"analyzer":"ik_max_word","text":"人工智能知识库"}' 2>/dev/null \
    | python3 -c "import sys,json;t=json.load(sys.stdin);print(len(t.get('tokens',[])),'tokens')" 2>/dev/null) || IK_TEST=""
[[ -n "$IK_TEST" ]] && log_ok "Elasticsearch + IK: $IK_TEST" || log_error "ES 或 IK 分词器异常"

# Embedding API
EMBED_TEST=$(curl -sf -X POST http://localhost:8081/embed \
    -H 'Content-Type: application/json' \
    -d '{"inputs":"hello world"}' 2>/dev/null | head -c 80)
[[ -n "$EMBED_TEST" ]] && log_ok "Embedding API: 正常返回向量" || log_warn "Embedding API 可能还在加载模型"

# Reranker API
RERANK_TEST=$(curl -sf -X POST http://localhost:8082/rerank \
    -H 'Content-Type: application/json' \
    -d '{"query":"机器学习","texts":["深度学习是机器学习的子集"]}' 2>/dev/null | head -c 100)
[[ -n "$RERANK_TEST" ]] && log_ok "Reranker API: 正常返回排序结果" || log_warn "Reranker API 可能还在加载模型"

# RabbitMQ
MQ_TEST=$(curl -sf -u "${RABBITMQ_USER:-lili}:$RABBITMQ_PASSWORD" http://localhost:15672/api/overview 2>/dev/null | python3 -c "import sys,json;d=json.load(sys.stdin);print('queues:',d.get('queue_totals',{}).get('q',0))" 2>/dev/null) || MQ_TEST=""
[[ -n "$MQ_TEST" ]] && log_ok "RabbitMQ: $MQ_TEST" || log_error "RabbitMQ 管理接口异常"

# Nacos
NACOS_TEST=$(curl -sf http://localhost:8848/nacos/v1/console/health/liveness 2>/dev/null) || NACOS_TEST=""
if [[ "$NACOS_TEST" == *"true"* ]]; then
    log_ok "Nacos: 健康"
    # 先把 Nacos 服务端管理员密码对齐到 .env 的 NACOS_PASSWORD，
    # 否则后续配置导入 / 微服务注册会因鉴权失败(user not found)而报错。
    if [ -x "./nacos/init-config/set-nacos-password.sh" ]; then
        bash ./nacos/init-config/set-nacos-password.sh
    fi
    # 发布微服务所需的共享配置到 LILI_GROUP
    if [ -x "./nacos/init-config/import-nacos-configs.sh" ]; then
        log_info "正在导入 Nacos 共享配置..."
        bash ./nacos/init-config/import-nacos-configs.sh
    else
        log_warn "Nacos 配置导入脚本不存在，请手动执行: bash ./nacos/init-config/import-nacos-configs.sh"
    fi
else
    log_warn "Nacos 可能还在启动中，请稍后手动导入配置: bash ./nacos/init-config/import-nacos-configs.sh"
fi

# Prometheus
PROM_TEST=$(curl -sf http://localhost:9090/-/healthy 2>/dev/null) || PROM_TEST=""
[[ "$PROM_TEST" == "Prometheus is Healthy." ]] && log_ok "Prometheus: 健康" || log_warn "Prometheus 异常"

# Grafana
GRAFANA_TEST=$(curl -sf -o /dev/null -w "%{http_code}" http://localhost:3000 2>/dev/null) || GRAFANA_TEST=""
[[ "$GRAFANA_TEST" == "200" || "$GRAFANA_TEST" == "302" ]] && log_ok "Grafana: 可访问 (HTTP $GRAFANA_TEST)" || log_warn "Grafana 异常"

# Neo4j
NEO4J_TEST=$(curl -sf -o /dev/null -w "%{http_code}" http://localhost:7474 2>/dev/null) || NEO4J_TEST=""
[[ "$NEO4J_TEST" == "200" ]] && log_ok "Neo4j: 可访问 (HTTP 7474 / Bolt 7687)" || log_warn "Neo4j 异常"

echo ""

# ---------- 5. 输出摘要 ----------
log_info "========== 5/5 部署完成 — 服务访问地址 =========="
echo ""
printf "${CYAN}%-25s %-20s %s${NC}\n" "服务" "地址" "说明"
echo "------------------------------------------------------------"
printf "%-25s %-20s %s\n" "PostgreSQL"     "localhost:5432"       "业务主库 (无向量扩展)"
printf "%-25s %-20s %s\n" "Milvus"         "localhost:19530"      "向量数据库"
printf "%-25s %-20s %s\n" "Milvus WebUI"   "http://localhost:9091/webui/" "Milvus 管理界面"
printf "%-25s %-20s %s\n" "文件存储 (应用)"  "本地磁盘"            "${LILI_STORAGE_DIR:-E:/ai_knowledge-base/docker/data/files}"
printf "%-25s %-20s %s\n" "Redis"          "localhost:6379"       "缓存"
printf "%-25s %-20s %s\n" "Elasticsearch"  "localhost:9200"       "全文检索"
printf "%-25s %-20s %s\n" "Kibana"         "http://localhost:5601" "ES 可视化"
printf "%-25s %-20s %s\n" "RabbitMQ"       "localhost:5672/15672" "消息队列/管理面板"
printf "%-25s %-20s %s\n" "Nacos"          "http://localhost:8848/nacos" "注册中心/配置中心"
printf "%-25s %-20s %s\n" "TEI Embedding"  "localhost:8081"       "bge-m3 向量嵌入"
printf "%-25s %-20s %s\n" "TEI Reranker"   "localhost:8082"       "bge-reranker-v2-m3 重排"
printf "%-25s %-20s %s\n" "Prometheus"     "http://localhost:9090" "指标采集"
printf "%-25s %-20s %s\n" "Grafana"        "http://localhost:3000" "监控看板 (admin，密码见 .env)"
printf "%-25s %-20s %s\n" "Nginx"          "localhost:80"         "反向代理"
printf "%-25s %-20s %s\n" "Neo4j"          "localhost:7474/7687"  "知识图谱 (浏览器 / Bolt)"
echo ""
echo ""
log_info "常用操作命令:"
echo "  查看所有容器状态:  docker compose ps"
echo "  查看日志:          docker compose logs -f <service-name>"
echo "  停止所有服务:      docker compose down"
echo "  重启单个服务:      docker compose restart <service-name>"
echo "  清理数据(危险):    docker compose down -v"
echo ""
