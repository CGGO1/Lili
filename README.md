# Lili 知识库平台

**杭州 · 4 年正式开发经验 · 后端 / 全栈程序员**，在职，正在寻求更好的工作机会（跳槽）。

📮 邮箱：[1300023059@qq.com](mailto:1300023059@qq.com)

> 面向服装外贸垂直领域的企业级 AI 知识库平台 · RAG + Agent

Lili 是一个基于 **RAG（检索增强生成）** 与 **Agent** 的企业级知识库平台，面向服装外贸等垂直行业，将团队分散的文档、单据与业务知识沉淀为可检索、可问答、可协作的知识资产。

## 项目渊源

> 本项目基于开源项目 **[Argus](https://github.com/DevYangJC/Argus)** 改造而来。
> 在 Argus 原有 RAG + Agent 核心架构的基础上，进行了**行业化增强**（服装外贸垂直领域知识库、单据 OCR 识别、长期记忆、提示词工程等），并将项目由 Argus 更名为 **Lili**。
> 在此对 Argus 原作者致谢。

## 功能特性

- **知识库管理**：文档上传、解析、切片、向量化一站式管理
- **OCR 单据识别**：针对服装外贸业务单据的结构化识别（示例卖方名 `LILI (HONGKONG) GARMENT COMPANY LIMITED`）
- **RAG 智能问答**：基于向量检索 + 重排的检索增强问答
- **Agent 工作流**：可编排的智能体，串联检索、工具调用与业务动作
- **长期记忆**：跨会话的个性化记忆沉淀与维护
- **提示词工程**：领域提示词模板沉淀与复用
- **微服务架构**：Spring Cloud 微服务 + Nacos 注册 / 配置中心
- **可观测性**：Prometheus + Grafana 监控、统一日志

## 技术架构

| 层 | 技术 |
| --- | --- |
| 前端 | Vue 3 + TypeScript + Vite + Element Plus + Pinia |
| 后端 | Spring Boot / Spring Cloud（11 个 Maven 模块） |
| 注册 / 配置中心 | Nacos |
| 向量库 | Milvus |
| 图数据库 | Neo4j |
| 关系库 | PostgreSQL |
| 文件存储 | 本地磁盘（默认 `docker/data/files`） |
| 消息队列 | RabbitMQ |
| 缓存 | Redis |
| 编排 | Docker Compose（含 Nginx 反代、Prometheus、Grafana） |

> 业务文件（文档原文件 / 头像 / 聊天媒体）与 Milvus 向量数据都已改为宿主机本地磁盘，
> 全栈只使用本地磁盘。业务文件目录可用 `LILI_STORAGE_DIR` 覆盖（默认 `docker/data/files`），
> 向量数据默认在 `docker/data/milvus`，元数据在 `docker/data/etcd`。

## 目录结构

```
.
├── docker/                 # Docker Compose 编排、Nginx、.env 示例
├── docs/                   # 项目文档（见下方「文档索引」）
├── Lili-backend/           # Spring Boot / Spring Cloud 后端微服务
├── Lili-frontend/          # Vue 3 前端
├── logs/                   # 运行日志（git 忽略）
├── ocr-eval/               # OCR 识别评测脚本与数据集
├── qa-eval/                # 问答评测脚本
└── outputs/                # 生成物（git 忽略）
```

## 快速开始

> 所有密钥均通过 `docker/.env` 注入，**该文件不入库**；请基于示例创建你自己的本地配置。

1. 准备环境：安装 Docker / Docker Compose、JDK 17+、Node.js 20+。
2. 复制环境变量示例并填入你自己的密钥：
   ```bash
   cp docker/.env.example docker/.env
   # 编辑 docker/.env，至少填写 POSTGRES_PASSWORD / REDIS_PASSWORD /
   # NACOS_AUTH_TOKEN / ZHIPU_API_KEY / LILI_RAG_JWT_SECRET 等必填项
   ```
3. 一键启动：
   ```bash
   cd docker && docker compose up -d
   ```
4. 访问：
   - 前端：`http://localhost:5173`（或经 Nginx `http://localhost`）
   - 后端网关：`http://localhost:10000`
   - Nacos：`http://localhost:8848/nacos`
   - Grafana：`http://localhost:3000`

详细步骤见 [docs/部署文档.md](docs/部署文档.md) 与 [docs/Docker账号密码与访问指南.md](docs/Docker账号密码与访问指南.md)。

## 文档索引

- [架构文档](docs/架构文档.md)
- [部署文档](docs/部署文档.md)
- [Docker 文档](docs/Docker文档.md)
- [Docker 账号密码与访问指南](docs/Docker账号密码与访问指南.md)
- [使用文档](docs/使用文档.md)
- [接口文档](docs/接口文档.md)
- [OCR 识别模块设计与使用](docs/OCR识别模块设计与使用.md)
- [服装外贸垂直领域知识库](docs/服装外贸垂直领域知识库.md)
- [行业化改造方案](docs/行业化改造方案.md)
- [提示词工程](docs/提示词工程.md)
- [长期记忆模块设计与维护指南](docs/长期记忆模块设计与维护指南.md)
- [安全审计与优化建议](docs/安全审计与优化建议.md)
- [使用评测报告](docs/使用评测报告.md)

## Git 协作规范

- 默认分支：`main`
- 提交信息使用中文，建议格式：`类型: 简述`（如 `feat: 新增单据 OCR 识别`、`fix: 修复网关 CORS`、`docs: 补充部署文档`）
- **禁止提交敏感信息**：密码、API Key、内网 IP 等统一通过 `docker/.env` 本地配置；仓库仅保留 `*.env.example` 模板
- 提交前请确认：`git status` 中不包含 `.env`、密钥文件或 `logs/`
- 贡献方式：Fork 后提交 Pull Request

## 开源与隐私说明

- 本仓库**不包含任何真实密钥**：`docker/.env` 及所有 `*.log` 均被 `.gitignore` 忽略；文档与配置中的 IP、账号等均已使用**示例 / 假信息**（如 `192.168.1.100`）。
- 若需本地运行，请按上文「快速开始」基于 `docker/.env.example` 创建你自己的 `docker/.env`。
- 本项目由 Argus 改造而来，相关版权与许可证以原项目为准。

## License

本项目基于 [Argus](https://github.com/DevYangJC/Argus) 改造，版权归各自贡献者所有。本项目以 **MIT 许可证** 开源，详见仓库根目录 [LICENSE](LICENSE) 文件。
