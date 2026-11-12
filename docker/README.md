# Lili Docker 编排 — 快速入口

本目录承载 Lili 知识库平台的全部基础设施容器编排（14 个服务：PostgreSQL / Milvus / Elasticsearch+IK / Redis / RabbitMQ / Nacos / TEI×2 / Prometheus / Grafana / Neo4j / Nginx 等）。**全栈无对象存储**：业务文件在本地磁盘（默认 `./data/files`），Milvus 向量数据在 `./data/milvus`、etcd 元数据在 `./data/etcd`。

## 快速开始

```bash
cd docker
cp .env.example .env            # 编辑填入 ZHIPU_API_KEY、各密码、LILI_RAG_JWT_SECRET 等
bash download-models.sh         # 预下载 TEI 模型权重（约 4.5GB，国内走 ModelScope）
bash init-once.sh               # 首次初始化：构建 ES+IK 镜像 → 启动全部 → 导入 Nacos → 验证
```

日常启停：`bash start.sh` / `bash stop.sh`（Windows：`start.bat` / `stop.bat`；`stop.sh --purge` 会删除全部数据，危险）。

## 文档导航

- **完整 Docker 编排文档**：`../docs/Docker文档.md`（服务清单、环境变量、数据卷、GPU、监控、故障排查）
- **部署全流程**：`../docs/部署文档.md`
- **账号密码速查**：`../docs/Docker账号密码与访问指南.md`
- **架构与 API**：`../docs/架构文档.md`、`../docs/接口文档.md`

> ℹ️ 数据库初始化：`docker/sql/schema.sql` 会在 PostgreSQL 数据卷**首次创建时自动建表**（compose 已挂载 `./sql:/docker-entrypoint-initdb.d`）。如需手动导入或升级旧库，执行 `docker/sql/schema.sql`（详见《部署文档》第 5 节）。
