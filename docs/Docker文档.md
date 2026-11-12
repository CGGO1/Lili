# Lili 知识库平台 — Docker 文档

> 适用版本：V2.0
> 面向对象：运维 / 部署人员
> 本文说明 `docker/` 目录下容器编排的全部细节：服务清单、环境变量、脚本、卷、GPU、监控与故障排查。
> 部署全流程见《部署文档》，账号密码速查见《Docker账号密码与访问指南》。

---

## 目录

1. [编排总览](#1-编排总览)
2. [目录结构](#2-目录结构)
3. [环境变量（.env）](#3-环境变量env)
4. [一键脚本](#4-一键脚本)
5. [服务详情](#5-服务详情)
6. [网络与安全](#6-网络与安全)
7. [数据卷与备份](#7-数据卷与备份)
8. [GPU 与 TEI 模型服务](#8-gpu-与-tei-模型服务)
9. [监控栈](#9-监控栈)
10. [故障排查](#10-故障排查)

---

## 1. 编排总览

`docker/docker-compose.yml` 编排 **14 个容器**，覆盖：数据库、向量库、全文检索、缓存、消息队列、注册/配置中心、AI 推理、监控、图谱、反向代理；业务文件与向量数据均存放于宿主机本地目录。

```text
对外入口：Nginx :80/:443（唯一暴露 0.0.0.0）
其余容器：仅绑定 127.0.0.1（本机可访问，局域网不可直连）
容器网络：lili-net（bridge，子网 172.28.0.0/16），容器间用服务名互访
```

| 类别 | 服务 | 容器名 | 镜像 |
| --- | --- | --- | --- |
| 数据库 | postgresql | lili-postgres | postgres:16-alpine |
| 向量库 | milvus-standalone | lili-milvus | milvusdb/milvus:latest |
| | etcd | lili-etcd | quay.io/coreos/etcd:v3.5.19 |
| 向量数据 | Milvus 本地磁盘（无容器） | — | — |
| 文件存储 | 宿主机本地磁盘（无容器） | — | — |
| 缓存 | redis | lili-redis | redis:7.4-alpine |
| 全文检索 | elasticsearch | lili-elasticsearch | lili-es-ik:8.17.0（自建） |
| | kibana | lili-kibana | kibana:8.17.0 |
| 消息队列 | rabbitmq | lili-rabbitmq | rabbitmq:3.13-management-alpine |
| 注册/配置 | nacos | lili-nacos | nacos/nacos-server:v2.5.3 |
| AI 推理 | tei-embedding | lili-tei-embedding | ghcr.io/huggingface/text-embeddings-inference:turing-1.8 |
| | tei-reranker | lili-tei-reranker | ghcr.io/huggingface/text-embeddings-inference:turing-1.8 |
| 监控 | prometheus | lili-prometheus | prom/prometheus:v2.55.1 |
| | grafana | lili-grafana | grafana/grafana:11.4.0 |
| 图数据库 | neo4j | lili-neo4j | neo4j:5.26-community |
| 反向代理 | nginx | lili-nginx | nginx:1.27-alpine |

---

## 2. 目录结构

```text
docker/
├── docker-compose.yml          # 16 个服务的编排定义
├── .env.example                # 环境变量模板（复制为 .env 后修改）
├── .gitignore                  # 忽略 .env 等敏感文件
├── start.sh / start.bat        # 日常启动（含健康等待）
├── stop.sh / stop.bat          # 日常停止（保留数据卷；--purge 才删数据）
├── init-once.sh                # 首次初始化：构建 ES+IK → 启动全部 → 导入 Nacos → 验证
├── download-models.sh          # 从 ModelScope 预下载 TEI 模型权重到 teidata 卷
├── check-gpu.bat               # Windows 下检测 Docker GPU 支持
├── es/Dockerfile               # ES 8.17 + IK 分词器镜像构建
├── nacos/init-config/          # Nacos 共享配置：lili-common / lili-ai / lili-datasource
│   └── import-nacos-configs.sh # 配置导入脚本
├── nginx/nginx.conf            # 主配置（upstream、gzip、SSE）
├── nginx/conf.d/default.conf   # 站点反代配置
├── prometheus/prometheus.yml   # 抓取配置
└── grafana/provisioning/       # 数据源自动配置
```

> 说明：compose 中 PostgreSQL 已挂载 `./sql:/docker-entrypoint-initdb.d:ro`，仓库内 `sql/schema.sql` 会在数据卷**首次创建时自动建表**。如需手动导入或升级旧库，执行 `docker/sql/schema.sql`（见《部署文档》第 5 节）。

---

## 3. 环境变量（.env）

从 `.env.example` 复制并修改（`cp .env.example .env`）。Compose 使用 `${VAR:?}` 强制校验，**关键变量缺失时 `docker compose up` 直接报错**。

| 分组 | 变量 | 默认 | 说明 |
| --- | --- | --- | --- |
| PostgreSQL | `POSTGRES_PORT` / `POSTGRES_USER` / `POSTGRES_PASSWORD` / `POSTGRES_DB` | 5432 / lili / 必填 / lili_db | 容器账号密码 |
| | `DB_PASSWORD` | 必填 | 后端数据源密码（需与 `POSTGRES_PASSWORD` 一致） |
| Milvus | `MILVUS_PORT` / `MILVUS_METRICS_PORT` | 19530 / 9091 | gRPC / 健康端口 |
| Milvus 本地数据 | `LILI_MILVUS_DATA_DIR` / `LILI_ETCD_DATA_DIR` | 空（`./data/milvus`、`./data/etcd`） | 向量与 etcd 元数据的宿主机目录，可填绝对路径 |
| 应用文件存储 | `LILI_STORAGE_DIR` / `LILI_STORAGE_BUCKET` | `E:/ai_knowledge-base/docker/data/files` / lili-rag-documents | 后端各微服务必须指向同一目录 |
| Redis | `REDIS_PORT` / `REDIS_PASSWORD` | 6379 / 必填 | AOF + 256MB LRU |
| ES/Kibana | `ES_PORT` / `ES_TRANSPORT_PORT` / `KIBANA_PORT` | 9200 / 9300 / 5601 | |
| RabbitMQ | `RABBITMQ_AMQP_PORT` / `RABBITMQ_MGMT_PORT` / `RABBITMQ_USER` / `RABBITMQ_PASSWORD` | 5672 / 15672 / lili / 必填 | |
| Nacos | `NACOS_PORT` / `NACOS_GRPC_PORT` / `NACOS_GRPC2_PORT` / `NACOS_USERNAME` / `NACOS_PASSWORD` / `NACOS_AUTH_TOKEN` | 8848 / 9848 / 9849 / nacos / nacos / 必填 | `NACOS_AUTH_TOKEN` 是服务间鉴权令牌（Base64） |
| TEI | `TEI_EMBEDDING_PORT` / `TEI_RERANKER_PORT` | 8081 / 8082 | 模型读 `teidata` 卷，无需联网 |
| 监控 | `PROMETHEUS_PORT` / `GRAFANA_PORT` / `GRAFANA_ADMIN` / `GRAFANA_PASSWORD` | 9090 / 3000 / admin / 必填 | |
| Nginx | `NGINX_HTTP_PORT` / `NGINX_HTTPS_PORT` | 80 / 443 | |
| 智谱 | `ZHIPU_API_KEY` | 必填 | 免费模型 `glm-4.7-flash` / `glm-4.6v-flash` 共用（后端注入） |
| 登录安全 | `LOGIN_MAX_FAILED_ATTEMPTS` / `LOGIN_LOCKOUT_MINUTES` | 5 / 15 | |
| Cookie 安全 | `LILI_RAG_REFRESH_COOKIE_SECURE` | false | 生产启用 HTTPS 后设为 true，Refresh Token 仅经 HTTPS 传输 |
| JWT | `LILI_RAG_JWT_SECRET` | 必填 | ≥32 字节，所有服务共用 |
| 开发管理员 | `LILI_RAG_DEV_ADMIN_USERNAME` / `LILI_RAG_DEV_ADMIN_EMAIL` / `LILI_RAG_DEV_ADMIN_PASSWORD` | admin / admin@qq.com / 必填 | dev profile 初始管理员 |
| 后端 profile | `SPRING_PROFILES_ACTIVE` | docker | 仅后端容器化部署时使用 |

---

## 4. 一键脚本

### 4.1 首次部署

```bash
cd docker
cp .env.example .env          # 编辑填入真实值
bash download-models.sh       # 预下载模型（约 4.5GB，幂等/断点续传）
bash init-once.sh             # 构建 ES+IK → 启动全部 → 导入 Nacos → 验证
```

`init-once.sh` 关键点：

- 校验 `teidata` 卷内模型文件是否存在，缺失时提示先执行 `download-models.sh` 并退出（避免 TEI 无限重启）。
- 分批启动并按依赖等待健康：PG → ES/Kibana → Milvus(etcd+本地磁盘) → Nacos → 监控/代理 → TEI。
- Nacos 健康后自动调用 `import-nacos-configs.sh` 发布 3 份共享配置到 `LILI_GROUP`。
- 最后逐项功能验证并输出访问地址。

### 4.2 日常启停

```bash
bash start.sh      # 启动全部 + 健康等待
bash stop.sh       # 停止（保留数据卷）
bash stop.sh --purge   # 停止并删除全部数据卷（危险！含模型权重）
# Windows: start.bat / stop.bat / stop.bat --purge
```

### 4.3 单服务操作

```bash
docker compose ps
docker compose logs -f lili-tei-embedding
docker compose restart lili-nacos
docker compose up -d --force-recreate tei-embedding tei-reranker
```

---

## 5. 服务详情

### 5.1 PostgreSQL（业务主库）

- 镜像 `postgres:16-alpine`，容器 `lili-postgres`，端口 127.0.0.1:5432。
- **不使用 pgvector**：向量数据全部由 Milvus 承担。
- 初始化 SQL 挂载点 `./sql` 已包含 `schema.sql`，PostgreSQL 数据卷首次创建时自动建表；手动导入或升级旧库亦可用 `docker/sql/schema.sql`。
- 健康检查：`pg_isready`；资源限制 2GB。

### 5.2 Milvus Standalone（向量库）

- `COMMON_STORAGETYPE=local`：向量/segment 写入 `LOCALSTORAGE_PATH`（默认 `/var/lib/milvus/data/`，宿主目录 `./data/milvus`）；etcd 元数据在 `./data/etcd`。**不依赖任何对象存储服务**。
- **注意**：向量库为全新空库，需重新摄入文档重建向量；`docker/data` 为持久化目录，直接复制即可备份。
- 集合 `lili_document_chunks`：1024 维（bge-m3）、IVF_FLAT + COSINE，由 ingestion-service 启动时自动创建（`initialize-schema: true`）。
- WebUI：http://localhost:9091/webui/。

### 5.3 Elasticsearch + Kibana（全文检索）

- 使用自建镜像 `lili-es-ik:8.17.0`（`docker/es/Dockerfile` 在线安装 IK 8.17.0；版本必须与 ES 严格一致）。
- xpack 安全关闭，仅绑定 127.0.0.1；`ES_JAVA_OPTS=-Xms512m -Xmx512m`，内存锁定。
- 索引：`lili_rag_document_chunks`（ik_max_word 分词）。
- 自定义词典需放入 IK 插件目录并重建镜像。
- Linux 宿主机需 `vm.max_map_count=262144`。

### 5.4 应用文件存储（本地磁盘）

业务文件（文档原文件、头像、聊天媒体）保存在宿主机本地磁盘，**不启动任何对象存储容器**。
目录由各服务的 `storage.local.root-dir`（环境变量 `LILI_STORAGE_DIR`）决定，默认为 `E:/ai_knowledge-base/docker/data/files`，
布局为 `<root>/<bucket>/<objectKey>`；**所有微服务必须指向同一目录**（多机部署需换共享磁盘或 S3 兼容存储）。

| 实例 | 位置 | 用途 |
| --- | --- | --- |
| 应用文件 | 本地磁盘 `docker/data/files` | 文档原文件、头像、聊天媒体 |
| Milvus 向量数据 | 本地磁盘 `./data/milvus/data/` | 向量 / segment 文件 |

> Milvus 2.5.8 通过 `COMMON_STORAGETYPE=local` 直接写本地磁盘；etcd 仅存元数据，不需要对象存储。

### 5.5 Redis（缓存 / 限流 / 锁）

- AOF 持久化，`--maxmemory 256mb --maxmemory-policy allkeys-lru`。
- 网关限流、检索缓存（TTL 10 分钟）、长期记忆缓存、分布式锁均依赖它。

### 5.6 RabbitMQ（异步任务）

- 管理台 127.0.0.1:15672（账号 lili）；AMQP 5672。
- 文档摄入任务（DLQ + 重试）、LLM 用量事件、群组生命周期事件。

### 5.7 Nacos（注册/配置中心）

- 端口 8848（HTTP）+ 9848/9849（gRPC）；`MODE=standalone`，内置 Derby 存储。
- 已开启鉴权：`NACOS_AUTH_ENABLE=true`、`NACOS_AUTH_TOKEN`（服务间令牌）、`serverIdentity` 头。
- 控制台默认账号 `nacos/nacos`（`.env` 的 `NACOS_PASSWORD` 供后端/脚本连接使用）。
- 共享配置 3 份（`LILI_GROUP` 组）：`lili-common.yaml` / `lili-ai.yaml` / `lili-datasource.yaml`。

### 5.8 Neo4j（知识图谱）

- 端口 7474（管理台）/ 7687（Bolt）；账号 `neo4j`，密码 `NEO4J_PASSWORD`（缺省 `lilineo4j`）。
- APOC 插件已启用；heap 512M-1G。
- graph-service 通过 HTTP 事务 API 读写（`lili.rag.neo4j.*`）。

### 5.9 Nginx（反向代理）

- 唯一对外入口（0.0.0.0:80/443）；`client_max_body_size 100m`。
- 默认经 upstream `backend_app` 把全部请求反代到网关 `:10000`；`proxy_buffering off` 保证 SSE 逐字推送。
- 已输出安全响应头（`X-Content-Type-Options` / `X-Frame-Options` / `Referrer-Policy`）。
- 改路由编辑 `nginx/conf.d/*.conf` 后 `docker compose restart nginx`。
- 生产建议：HTTPS 证书放 `nginx-certs` 卷；前端 SPA 部署方式见《部署文档》第 9 节。

---

## 6. 网络与安全

- 自定义网络 `lili-net`（bridge，172.28.0.0/16），容器间通过服务名互访（如 `postgresql`、`redis`、`milvus-standalone`）。
- **端口绑定策略**：除 Nginx 外全部绑定 `127.0.0.1`，局域网用户只能经 Nginx（80/443）访问；后端服务在宿主机运行时经 `host.docker.internal` 访问容器。
- 公网暴露前务必修改所有默认密码；ES/Kibana/Prometheus/TEI 当前无鉴权，仅限内网。
- `.env` 已在 `docker/.gitignore` 忽略，切勿提交真实凭据。

---

## 7. 数据卷与备份

### 7.1 卷清单

| 卷 | 服务 | 内容 | 规模参考 |
| --- | --- | --- | --- |
| postgres-data | PG | 业务数据 | 增长 |
| ./data/milvus（bind） | Milvus 本地向量数据 | 向量/segment | 增长 |
| ./data/etcd（bind） | etcd 元数据 | 集合/段元数据 | 小 |
| ./data/files | 宿主机（非 Docker 卷） | 业务原文件/附件 | 增长 |
| redis-data | Redis | AOF | 小 |
| rabbitmq-data | RabbitMQ | 元数据 | 小 |
| nacos-data / nacos-logs | Nacos | Derby 配置 | 小 |
| elasticsearch-data | ES | 索引 | 增长 |
| **teidata** | TEI ×2 | **bge-m3 + reranker 权重 ~4.5GB** | **勿丢失** |
| prometheus-data | Prometheus | 时序（保留 7 天） | 中等 |
| grafana-data | Grafana | 看板 | 小 |
| nginx-certs | Nginx | TLS 证书 | 小 |
| neo4j-data | Neo4j | 图谱 | 增长 |

### 7.2 备份要点

```bash
# PG
docker exec lili-postgres pg_dump -U Lili lili_db > backup_$(date +%Y%m%d).sql

# 应用文件（本地磁盘，目录以 LILI_STORAGE_DIR 为准）
cp -a "./data/files" ./backup/storage/

# Neo4j
docker exec lili-neo4j cypher-shell -u neo4j -p "$NEO4J_PASSWORD" \
  "CALL apoc.export.cypher.all('/backup/graph.cypher',{})"
```

### 7.3 数据安全规则

| 操作 | 是否丢数据 |
| --- | --- |
| `start.sh` / `stop.sh` | 不丢 |
| `docker compose down`（不带 -v） | 不丢 |
| `stop.sh --purge` / `down -v` / `volume rm` | **全部删除（含模型权重）** |
| Docker Desktop Reset / `wsl --unregister` | **全部删除** |

> 日常只用 `start.sh`/`stop.sh`；`--purge`、`-v`、Reset 会清空含 4.5GB 模型在内的所有数据。

---

## 8. GPU 与 TEI 模型服务

### 8.1 硬件要求

- NVIDIA GPU，**Turing 架构及以上**（GTX 16 系 / RTX 20 系+）；GTX 10 系（Pascal）不支持 TEI `turing` 镜像。
- 显存 ≥6GB（bge-m3 ~3.5GB + reranker ~2GB 共享一张卡）。
- Linux：NVIDIA 驱动 ≥535 + nvidia-container-toolkit；Windows：Docker Desktop 启用 GPU（可用 `check-gpu.bat` 检测）。

### 8.2 模型加载方式

TEI 容器 `MODEL_ID` 指向卷内本地路径（`/data/bge-m3`、`/data/bge-reranker-v2-m3`），权重由 `download-models.sh` 从 ModelScope 预下载。**不要删除 `teidata` 卷**；重下很慢（约 10 分钟，8MB/s）。

### 8.3 关键参数

```yaml
tei-embedding:
  MAX_BATCH_TOKENS: "8192"        # 低于默认 16384，避免 6GB 卡 OOM
  MAX_CLIENT_BATCH_SIZE: "32"
tei-reranker:
  MAX_BATCH_TOKENS: "8192"        # TEI 要求 >= 模型 max_input_length(8192)
  MAX_CONCURRENT_REQUESTS: "16"
```

### 8.4 无 GPU 时的降级行为

- TEI 容器不会启动（`deploy.resources.reservations.devices` 无 GPU 时容器启动失败）。
- 后果：文档无法向量化入库、问答无法检索；reranker 关闭后（`RERANKER_ENABLED=false`）检索可降级为 RRF 融合。
- 平台其余功能（账号、群组、聊天室、文档管理）仍可用。

---

## 9. 监控栈

### 9.1 Prometheus

- 抓取间隔 15s（后端 10s）；`storage.tsdb.retention.time=7d`。
- 抓取目标：Prometheus 自身、后端 8 个服务（`host.docker.internal:10000-10070`，含 graph-service）、Milvus（`/healthz`→`/_prometheus/metrics` 由 milvus-standalone:9091 暴露）、ES（`/_prometheus/metrics`）、RabbitMQ（`/api/metrics`，basic_auth）、Nacos（`/nacos/actuator/prometheus`）。

### 9.2 Grafana

- 管理员 `admin` / `GRAFANA_PASSWORD`；已禁止注册。
- provisioning 预置数据源：Prometheus（默认）、Elasticsearch（`lili-logs`）。
- 已安装插件：`grafana-clock-panel`、`grafana-piechart-panel`。

### 9.3 应用内监控

无需登录各中间件管理台——管理员在应用内「监控中心」即可看到中间件探活、向量 collection、Agent 调用、匹配度分布（由 metrics-service 提供，见《接口文档》第 13 节）。

---

## 10. 故障排查

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| `request returned 500` | Docker Desktop 未启动 | 打开 Docker Desktop 等待引擎就绪 |
| 容器 OOM 反复重启 | 内存限制不足 | `docker logs <c> --tail 50` 看退出原因；调大 `deploy.resources.limits.memory` |
| TEI 报 `could not communicate with the NVIDIA driver` | GPU 未启用 | 驱动 ≥525；Docker Desktop 开启 GPU；装 nvidia-container-toolkit；`check-gpu.bat` |
| TEI 无限重启 | 权重缺失 / 网络不可达 HF | `bash download-models.sh` 后 `docker compose up -d --force-recreate tei-*` |
| TEI 卡等待加载 | 显存不足 / 权重不完整 | 看 `RestartCount` 与日志；`du -sh teidata`；调低 `MAX_BATCH_TOKENS` |
| Milvus 集群不健康 | etcd 未就绪或本地数据目录不可写 | 检查 `./data/etcd`、`./data/milvus` 权限，看 `docker logs lili-milvus` |
| ES 起不来 | `vm.max_map_count` 低 / IK 版本不匹配 | `sysctl -w vm.max_map_count=262144`；IK 必须 8.17.0 |
| Nacos 登录 403 | 鉴权令牌/账号问题 | 控制台用 `nacos/nacos`；服务端令牌用 `NACOS_AUTH_TOKEN` |
| 后端连不上中间件 | 换机器后 IP 变了 | 覆盖 `DB_HOST`、`REDIS_HOST` 等环境变量（见《部署文档》10.2） |
| Nginx 502 | `proxy_pass` 指向的网关地址不对 | 改 `nginx/conf.d/default.conf` 为实际网关 IP:10000 后 restart |

---

> 文档结束。部署全流程见《部署文档》；账号密码速查见《Docker账号密码与访问指南》。
