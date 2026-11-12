@echo off
REM ============================================================
REM  Lili AI Knowledge Base — 一键启动脚本 (Windows)
REM  用途:  启动 docker-compose.yml 中定义的所有基础设施服务
REM  使用:  start.bat
REM  说明:  日常启停使用本脚本；首次部署请先执行 init-once.sh
REM ============================================================

chcp 65001 >nul 2>nul
setlocal enabledelayedexpansion

title "Lili - Starting Services..."

cd /d "%~dp0"

echo.
echo ============================================================
echo   Lili AI Knowledge Base — Windows 一键启动
echo ============================================================
echo.

REM ---------- 前置检查 ----------
where docker >nul 2>nul
if errorlevel 1 (
    echo [ERROR] Docker 未安装或不在 PATH 中
    pause
    exit /b 1
)

docker info >nul 2>nul
if errorlevel 1 (
    echo [ERROR] Docker 引擎未运行！请先启动 Docker Desktop
    pause
    exit /b 1
)
echo [OK] Docker 引擎运行中

if not exist .env (
    echo [WARN] .env 不存在，从 .env.example 复制...
    copy .env.example .env >nul
    echo [WARN] 请编辑 .env 填入实际配置后重新运行
    pause
    exit /b 1
)
echo [OK] .env 配置文件已存在

REM ---------- 加载 .env 供健康检查使用 ----------
for /f "usebackq tokens=1,* delims==" %%A in (".env") do (
    if not "%%B"=="" set "%%A=%%B"
)

REM GPU 可选检查
nvidia-smi >nul 2>nul
if not errorlevel 1 (
    for /f "tokens=2 delims=," %%A in ('nvidia-smi --query-gpu=name --format=csv,noheader 2^>nul') do set GPU_NAME=%%A
    for /f "tokens=2 delims=," %%A in ('nvidia-smi --query-gpu=memory.total --format=csv,noheader,nounits 2^>nul') do set VRAM_MB=%%A
    set /a VRAM_GB=!VRAM_MB! / 1024 / 1024
    echo [OK] GPU: %GPU_NAME% (%VRAM_GB%GB VRAM) — TEI 服务将启动
) else (
    echo [WARN] 未检测到 NVIDIA GPU — TEI 容器将跳过
)

echo.

REM ---------- 启动所有服务 ----------
echo [INFO] 正在启动所有基础设施服务...
echo.

docker compose up -d

if errorlevel 1 (
    echo [ERROR] docker compose up 失败！请检查 .env 配置和 docker-compose.yml
    pause
    exit /b 1
)

REM ---------- 等待关键服务就绪 ----------
echo.
echo [INFO] 等待关键服务就绪...
echo.

REM PostgreSQL
echo [INFO]   等待 PostgreSQL...
set PG_READY=0
for /l %%i in (1,1,30) do (
    docker exec lili-postgres pg_isready -U lili -d lili_db >nul 2>nul
    if not errorlevel 1 (
        echo [OK]     PostgreSQL 已就绪
        set PG_READY=1
        goto :pg_done
    )
    timeout /t 2 /nobreak >nul
)
:pg_done
if %PG_READY% equ 0 echo [WARN]   PostgreSQL 等待超时

REM Redis
echo [INFO]   等待 Redis...
set REDIS_READY=0
for /l %%i in (1,1,15) do (
    redis-cli -h localhost -p 6379 -a %REDIS_PASSWORD% ping >nul 2>nul
    if not errorlevel 1 (
        findstr /C:"PONG" >nul
        if not errorlevel 1 (
            echo [OK]     Redis 已就绪 (PONG)
            set REDIS_READY=1
            goto :redis_done
        )
    )
    timeout /t 2 /nobreak >nul
)
:redis_done
if %REDIS_READY% equ 0 echo [WARN]   Redis 等待超时

REM Elasticsearch
echo [INFO]   等待 Elasticsearch...
set ES_READY=0
for /l %%i in (1,1,40) do (
    curl -sf http://localhost:9200/_cluster/health >nul 2>nul
    if not errorlevel 1 (
        echo [OK]     Elasticsearch 已就绪
        set ES_READY=1
        goto :es_done
    )
    timeout /t 3 /nobreak >nul
)
:es_done
if %ES_READY% equ 0 echo [WARN]   Elasticsearch 等待超时

REM Milvus
echo [INFO]   等待 Milvus...
set MILVUS_READY=0
for /l %%i in (1,1,30) do (
    curl -sf http://localhost:9091/healthz >nul 2>nul
    if not errorlevel 1 (
        echo [OK]     Milvus 已就绪
        set MILVUS_READY=1
        goto :milvus_done
    )
    timeout /t 3 /nobreak >nul
)
:milvus_done
if %MILVUS_READY% equ 0 echo [WARN]   Milvus 等待超时

REM Nacos
echo [INFO]   等待 Nacos...
set NACOS_READY=0
for /l %%i in (1,1,20) do (
    curl -sf http://localhost:8848/nacos/v1/console/health/liveness >nul 2>nul
    if not errorlevel 1 (
        echo [OK]     Nacos 已就绪
        set NACOS_READY=1
        goto :nacos_done
    )
    timeout /t 3 /nobreak >nul
)
:nacos_done
if %NACOS_READY% equ 0 echo [WARN]   Nacos 可能还在初始化

REM TEI (仅当有 GPU 时)
nvidia-smi >nul 2>nul
if not errorlevel 1 (
    echo [INFO]   等待 TEI Embedding (bge-m3)...
    set EMB_READY=0
    for /l %%i in (1,1,60) do (
        curl -sf http://localhost:8081/info >nul 2>nul
        if not errorlevel 1 (
            echo [OK]     TEI Embedding 已就绪
            set EMB_READY=1
            goto :emb_done
        )
        timeout /t 5 /nobreak >nul
    )
:emb_done
    if %EMB_READY% equ 0 echo [WARN]   TEI Embedding 等待超时（模型可能仍在加载）

    echo [INFO]   等待 TEI Reranker (bge-reranker-v2-m3)...
    set RERANK_READY=0
    for /l %%i in (1,1,60) do (
        curl -sf http://localhost:8082/info >nul 2>nul
        if not errorlevel 1 (
            echo [OK]     TEI Reranker 已就绪
            set RERANK_READY=1
            goto :rerank_done
        )
        timeout /t 5 /nobreak >nul
    )
:rerank_done
    if %RERANK_READY% equ 0 echo [WARN]   TEI Reranker 等待超时
)

REM RabbitMQ
echo [INFO]   等待 RabbitMQ...
set MQ_READY=0
for /l %%i in (1,1,15) do (
    curl -sf -u %RABBITMQ_USER%:%RABBITMQ_PASSWORD% http://localhost:15672/api/overview >nul 2>nul
    if not errorlevel 1 (
        echo [OK]     RabbitMQ 已就绪
        set MQ_READY=1
        goto :mq_done
    )
    timeout /t 2 /nobreak >nul
)
:mq_done
if %MQ_READY% equ 0 echo [WARN]   RabbitMQ 等待超时

REM Prometheus / Grafana
curl -sf http://localhost:9090/-/healthy >nul 2>nul && echo [OK]     Prometheus 已就绪 || echo [WARN]   Prometheus 可能尚未就绪
curl -sf -o nul -w "%%{http_code}" http://localhost:3000 >nul 2>nul | findstr /r "[23]" >nul && echo [OK]     Grafana 已就绪 || echo [WARN]   Grafana 可能尚未就绪

echo.

REM ---------- 输出状态摘要 ----------
echo [INFO] ========== 服务状态 ==========
docker compose ps --format "table {{.Name}}\t{{.Status}}\t{{.Ports}}"
echo.

echo [INFO] ========== 访问地址 ==========
echo   服务                地址                           说明
echo   ---------------------------------------------------------------------------------------
echo   前端应用            http://localhost               主入口 (通过 Nginx)
echo   Nacos 控制台        http://localhost:8848/nacos    注册中心 / 配置中心
echo   Grafana 监控        http://localhost:3000          监控看板
echo   RabbitMQ 管理       http://localhost:15672         消息队列面板
echo   文件存储            本地磁盘                       E:\ai_knowledge-base\docker\data\files（或 .env 的 LILI_STORAGE_DIR）
echo   Kibana              http://localhost:5601          ES 可视化
echo   Prometheus          http://localhost:9090          指标采集
echo   Milvus WebUI        http://localhost:9091/webui/   向量库管理
echo   TEI Embedding API   http://localhost:8081          bge-m3 向量嵌入
echo   TEI Reranker API    http://localhost:8082          bge-reranker 重排
echo.
echo   默认账号密码:
echo     前端管理员:     见 .env / 部署文档（首次登录后立即修改）
echo     Nacos:          nacos / nacos
echo     Grafana:        admin / GRAFANA_PASSWORD（见 .env）
echo     RabbitMQ:       %RABBITMQ_USER% / %RABBITMQ_PASSWORD%（见 .env）
echo     文件存储:      本地磁盘，无账号（目录见上方访问地址）
echo.
echo [OK] 所有服务已启动完成！
echo     查看日志:  docker compose logs -f ^<service-name^>
echo     停止服务:  stop.bat
echo.

pause
