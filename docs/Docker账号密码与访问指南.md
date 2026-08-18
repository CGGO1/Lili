# Docker 服务账号密码与访问指南

> 适用范围：本项目 `docker/` 目录下的所有基础设施容器（基于 `docker-compose.yml` 与 `.env`）。
> 数据来源为仓库内真实配置文件，**如修改 `.env` 请同步更新本文档**。
> 生效前提：已在 `docker/` 目录执行过 `bash init-once.sh` 并完成 `docker compose up -d`。

---

## 一、凭证总览表

| 服务 | 容器名 | 访问地址 | 端口 | 用户名 | 密码 |
| --- | --- | --- | --- | --- | --- |
| PostgreSQL | `lili-postgres` | `localhost:5432` | 5432 | `lili` | `（见 docker/.env 的 POSTGRES_PASSWORD）` |
| Milvus | `lili-milvus` | `localhost:19530` (gRPC) | 19530 | 无（无鉴权） | 无 |
| Milvus WebUI | `lili-milvus` | http://localhost:9091/webui/ | 9091 | 无 | 无 |
| Milvus 内部 MinIO | `lili-minio-internal` | `localhost:19000` / 控制台 `:19001` | 19000/19001 | `minioadmin` | `（见 docker/.env 的 MINIO_INTERNAL_PASSWORD）` |
| 应用 MinIO | `lili-minio-app` | `localhost:9000` / 控制台 `:9001` | 9000/9001 | `lili_minio` | `（见 docker/.env 的 APP_MINIO_ROOT_PASSWORD）` |
| Redis | `lili-redis` | `localhost:6379` | 6379 | 无（仅密码） | `（见 docker/.env 的 REDIS_PASSWORD）` |
| Elasticsearch | `lili-elasticsearch` | http://localhost:9200 | 9200 | 无（xpack 关闭） | 无 |
| Kibana | `lili-kibana` | http://localhost:5601 | 5601 | 无 | 无 |
| RabbitMQ | `lili-rabbitmq` | AMQP `localhost:5672` / 管理台 `:15672` | 5672/15672 | `lili` | `（见 docker/.env 的 RABBITMQ_PASSWORD）` |
| Nacos | `lili-nacos` | http://localhost:8848/nacos | 8848 | `nacos` | `nacos`（控制台默认账号） |
| TEI Embedding | `lili-tei-embedding` | http://localhost:8081 | 8081 | 无（REST API） | 无 |
| TEI Reranker | `lili-tei-reranker` | http://localhost:8082 | 8082 | 无（REST API） | 无 |
| Prometheus | `lili-prometheus` | http://localhost:9090 | 9090 | 无 | 无 |
| Grafana | `lili-grafana` | http://localhost:3000 | 3000 | `admin` | `（见 docker/.env 的 GRAFANA_PASSWORD）` |
| Nginx | `lili-nginx` | http://localhost:80 | 80/443 | 无（反向代理） | 无 |
| Neo4j | `lili-neo4j` | http://localhost:7474（管理台）/ Bolt `localhost:7687` | 7474/7687 | `neo4j` | `（见 docker/.env 的 NEO4J_PASSWORD，缺省回退 lilineo4j）` |

> **说明**
> - **Milvus 内部 MinIO**（`19000/19001`）仅供 Milvus standalone 存储向量数据，一般无需人工登录；如需查看 bucket 才用它的账号。
> - **Nacos 控制台**默认账号 `nacos/nacos`；`.env` 里的 `NACOS_AUTH_TOKEN` 是服务间鉴权令牌（用于微服务注册鉴权），**不是控制台登录密码**。
> - **Elasticsearch / Kibana** 已关闭 `xpack.security`，直接访问即可，无需账号。
> - **TEI / Prometheus / Nginx** 均不鉴权，通过地址直接调用或打开网页。
> - **Neo4j** 为知识图谱存储，管理台 http://localhost:7474 用 `neo4j` / 上述密码登录；后端 `graph-service` 通过 Bolt `localhost:7687` 连接。

---

## 一之补、监控中心与知识图谱（应用内可视化）

docker 里的基础设施（PG / Milvus / Redis / ES / RabbitMQ / Nacos / TEI / MinIO）以及向量库、知识图谱的
**使用结果现在统一在应用前端可见**，无需逐个登录各中间件管理台：

- **菜单「中间件监控」**（`/app/admin/monitor/infrastructure`）：实时探活各中间件，展示状态(UP/DOWN/DEGRADED)、
  探活耗时与关键指标（ES 集群状态、RabbitMQ 消息积压、TEI 模型名等）。
- **菜单「向量监控」**（`/app/admin/monitor/vector`）：直连 Milvus，展示各 collection 的实体数、维度与索引状态。
- **菜单「Agent 监控」「匹配度监控」**：规划中，后端埋点（T7/T8）接入后即可展示 Agent 调用与 rerank 分数分布。
- **菜单「知识图谱」**（`/app/graph`）：基于 Neo4j 的实体-关系力导向图，支持文本规则抽取与按分组查看。

> 以上接口均需管理员权限，由 `lili-metrics-service`（监控）与 `lili-graph-service`（图谱）提供，
> 经网关 `lb://lili-metrics-service`、`lb://lili-graph-service` 路由。

---

## 二、逐项登录与使用方法

### 1. PostgreSQL（业务主库）

- **命令行（宿主机装了 psql）**
  ```bash
  psql -h localhost -p 5432 -U Lili -d lili_db
  # 密码：（见 docker/.env 的 POSTGRES_PASSWORD）
  ```
- **进入容器内部**
  ```bash
  docker exec -it lili-postgres psql -U Lili -d lili_db
  ```
- **图形工具（DBeaver / Navicat / DataGrip）**
  - Host：`localhost`　Port：`5432`　Database：`lili_db`
  - User：`lili`　Password：`（见 docker/.env 的 POSTGRES_PASSWORD）`
- **注意**：本项目不使用 pgvector 扩展，向量数据全部由 Milvus 承担。

### 2. Milvus（向量数据库）

- **客户端连接（Python `pymilvus`）**
  ```python
  from pymilvus import MilvusClient
  client = MilvusClient(uri="http://localhost:19530")
  ```
- **可视化（Milvus WebUI）**
  浏览器打开 http://localhost:9091/webui/ ，无需登录，可直接查看 collection、向量、索引。
- **Attu（官方 GUI，替代方案）**
  若另起 Attu 容器，连接地址填 `http://localhost:19530`，同样无密码。

### 3. MinIO（对象存储，两个实例）

应用文件存储使用 **应用 MinIO**；Milvus 用 **内部 MinIO**。

- **应用 MinIO 控制台**（推荐日常使用）
  浏览器打开 http://localhost:9001
  登录：`lili_minio` / `（见 docker/.env 的 APP_MINIO_ROOT_PASSWORD）`
  API 地址：`localhost:9000`（后端 `application` 配置中的 `minio.endpoint` 指向此）
- **内部 MinIO 控制台**（仅供 Milvus，一般不登录）
  浏览器打开 http://localhost:19001
  登录：`minioadmin` / `（见 docker/.env 的 MINIO_INTERNAL_PASSWORD）`
- **命令行（mc）**
  ```bash
  mc alias set lili-app http://localhost:9000 lili_minio （见 docker/.env 的 APP_MINIO_ROOT_PASSWORD）
  ```

### 4. Redis（缓存）

- **命令行**
  ```bash
  redis-cli -h localhost -p 6379 -a （见 docker/.env 的 REDIS_PASSWORD）
  # 或进入容器：
  docker exec -it lili-redis redis-cli -a （见 docker/.env 的 REDIS_PASSWORD）
  ```
- **图形工具**：Another Redis Desktop Manager / RedisInsight
  Host：`localhost`　Port：`6379`　Password：`（见 docker/.env 的 REDIS_PASSWORD）`
- 已开启 `appendonly` 持久化，内存上限 256MB（LRU 淘汰）。

### 5. Elasticsearch + Kibana（全文检索 + 可视化）

- **ES 直接调用**（无鉴权）
  ```bash
  curl http://localhost:9200/_cluster/health
  ```
- **Kibana 可视化**
  浏览器打开 http://localhost:5601 （已设为中文 `zh-CN`），无需登录。
  常用入口：Stack Management → Index Management 管理索引；Dev Tools 执行 DSL。
- **注意**：ES 已内置 IK 中文分词器（`ik_max_word` / `ik_smart`）。

### 6. RabbitMQ（消息队列）

- **管理控制台**（最常用）
  浏览器打开 http://localhost:15672
  登录：`lili` / `（见 docker/.env 的 RABBITMQ_PASSWORD）`
  可查看连接、队列、交换机、消息积压。
- **命令行（宿主机装了 rabbitmqctl）**
  ```bash
  rabbitmqctl -n lili-rabbitmq list_queues
  ```
- **应用连接**：AMQP 地址 `localhost:5672`，账号同上。

### 7. Nacos（注册中心 / 配置中心）

- **控制台**
  浏览器打开 http://localhost:8848/nacos
  登录：`nacos` / `nacos`
  可管理配置（`配置管理`）与服务注册（`服务管理`）。
- **后端连接**：微服务与导入脚本使用 `.env` 的 `NACOS_PASSWORD`（默认 `nacos`）访问 Nacos；若修改了控制台密码，必须同步 `.env` 与后端环境变量。
- **REST API 示例**（无需登录的健康检查）
  ```bash
  curl http://localhost:8848/nacos/v1/console/health/liveness
  ```
- **说明**：当前 `MODE=standalone`，使用内置 Derby 存储，开箱即用；`NACOS_AUTH_TOKEN` 用于微服务间鉴权，不影响控制台 `nacos/nacos` 登录。

### 8. TEI Embedding / Reranker（AI 推理服务）

均为 HuggingFace TEI 容器，无鉴权，仅提供 REST 接口（需 GPU）。

- **Embedding（bge-m3）** http://localhost:8081
  ```bash
  curl -X POST http://localhost:8081/embed \
    -H 'Content-Type: application/json' \
    -d '{"inputs":"你好世界"}'
  ```
- **Reranker（bge-reranker-v2-m3）** http://localhost:8082
  ```bash
  curl -X POST http://localhost:8082/rerank \
    -H 'Content-Type: application/json' \
    -d '{"query":"机器学习","texts":["深度学习是机器学习的子集"]}'
  ```
- 模型权重已预下载至 `teidata` 卷，无需联网。显存占用约 4~5GB（两张卡共享 6GB），需等待 `/info` 返回就绪。

### 9. Prometheus + Grafana（监控栈）

- **Prometheus** http://localhost:9090
  无登录，直接写 PromQL 查询指标；Targets 页面可看各服务抓取状态。
- **Grafana** http://localhost:3000
  登录：`admin` / `（见 docker/.env 的 GRAFANA_PASSWORD）`
  已预装 clock-panel、piechart 插件，并带 provisioning 数据源（Prometheus）。
  首次登录会强制改密码，可跳过（Skip）。

### 10. Nginx（反向代理）

- 监听 `:80`（HTTP）/ `:443`（HTTPS，需放证书到 `nginx-certs`）。
- 当前 `default.conf` 将所有请求反代到后端应用 `http://192.168.1.100:10000`（Spring Boot，端口 10000）。
- 无独立登录；要改路由编辑 `docker/nginx/conf.d/*.conf` 后 `docker compose restart nginx`。

---

## 三、外部密钥（非 Docker 登录，但同处 `.env`）

| 名称 | 值 | 用途 |
| --- | --- | --- |
| `ZHIPU_API_KEY` | `（见环境变量 ZHIPU_API_KEY）` | 后端 Spring Boot 调用智谱 GLM 对话/视觉模型（`glm-4.7` / `glm-4.6v-flash`） |
| `DEEPSEEK_API_KEY` | `（见环境变量 DEEPSEEK_API_KEY）` | **遗留变量**：运行时不再使用；仅 `qa-eval` 评测脚本当作 LLM 裁判 |
| `DEEPSEEK_BASE_URL` | `https://api.deepseek.com/v1` | 遗留变量（评测脚本默认端点） |
| `DEEPSEEK_MODEL` | `deepseek-v4-flash` | 遗留变量（评测脚本默认裁判模型） |
| `DEEPSEEK_EMBEDDING_MODEL` | `deepseek-embedding` | 遗留变量（实际向量化走本地 TEI bge-m3） |

> 这些属于第三方 API Key，不在 Docker 内登录，但和上面的账号密码一起存于 `.env`，请妥善保管，勿提交到公开仓库。当前对话模型为智谱 GLM（`ZHIPU_API_KEY`），DeepSeek 变量仅用于评测等辅助链路。

---

## 四、启动 / 停止 / 常用命令

```bash
cd docker

# 首次初始化（构建 ES+IK 镜像、下载模型、启动全部、功能验证）
bash init-once.sh

# 日常启动全部
docker compose up -d

# 仅启动基础服务
docker compose up -d postgresql redis rabbitmq app-minio

# 查看状态
docker compose ps

# 查看某服务日志
docker compose logs -f <service-name>   # 如 lili-postgres / lili-milvus

# 重启单个服务
docker compose restart <service-name>

# 停止（保留数据卷）
docker compose down

# 停止并清空所有数据（危险！会删除所有卷）
docker compose down -v
```

---

## 五、远程部署访问说明（分离式拓扑）

在「应用在本机、Docker 服务在远程高性能 PC」的拓扑下：

- 以上 `localhost` 均指**运行 Docker 的那台机器**。在另一台机器访问时，把 `localhost` 换成远程 PC 的内网 IP（如 `192.168.x.x`）。
- 确保远程 PC 防火墙放行对应端口（5432、19530、9000/9001、6379、9200、5601、5672/15672、8848、8081/8082、9090、3000、80）。
- 后端 `application` 配置里的各中间件地址也要填远程 PC 的 IP，而非 `localhost` 或 `host.docker.internal`（本机与远程分离时 `host.docker.internal` 不互通）。
- 单机组网测试时，容器间通过 `lili-net` 网桥互访，服务名即主机名（如 `postgresql`、`redis`、`milvus-standalone`）。

---

## 六、安全提醒

1. 本文档含真实生产级密码，**勿提交到公开/外部 Git 仓库**。`.env` 已在 `docker/.gitignore` 中忽略，但本 Markdown 文档若随仓库推送需注意。
2. 公网暴露前务必修改所有默认密码，尤其是 PostgreSQL、Redis、RabbitMQ、Grafana、MinIO、Nacos。
3. Elasticsearch / Kibana / Prometheus / TEI 当前无鉴权，仅限内网或经 Nginx + 认证后暴露。
4. `DEEPSEEK_API_KEY` 等同账号凭证，泄露会产生费用，发现泄露立即在 DeepSeek 平台重置。
