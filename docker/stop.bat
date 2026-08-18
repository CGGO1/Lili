@echo off
REM ============================================================
REM  Lili AI Knowledge Base — 一键停止脚本 (Windows)
REM  用份:  停止 docker-compose.yml 中定义的所有基础设施服务
REM  使用:  stop.bat
REM  说明:  数据卷保留，下次 start.bat 可快速恢复。
REM         如需彻底清理（含数据），使用:  stop.bat --purge
REM ============================================================

chcp 65001 >nul 2>nul
setlocal enabledelayedexpansion

title "Lili - Stopping Services..."

cd /d "%~dp0"

echo.
echo ============================================================
echo   Lili AI Knowledge Base — Windows 一键停止
echo ============================================================
echo.

REM ---------- 前置检查 ----------
where docker >nul 2>nul
if errorlevel 1 (
    echo [ERROR] Docker 未安装或不在 PATH 中
    pause
    exit /b 1
)

REM 检查是否有运行中的容器
docker compose ps >nul 2>nul
if errorlevel 1 (
    echo [WARN] 没有运行中的容器（或 compose 文件有问题），无需停止
    pause
    exit /b 0
)

REM ---------- 显示当前状态 ----------
echo [INFO] 当前运行的容器:
docker compose ps --format "table {{.Name}}\t{{.Status}}"
echo.

REM ---------- 判断是否彻底清理 ----------
set "PURGE_DATA="
if "%~1"=="--purge" set "PURGE_DATA=1"
if "%~1"=="-p" set "PURGE_DATA=1"

if defined PURGE_DATA (
    echo [WARN] ================================================
    echo [WARN]  将执行彻底清理：
    echo [WARN]    - 停止并删除所有容器
    echo [WARN]    - 删除所有数据卷（数据库、向量、索引、文件等）
    echo [WARN]    - 删除自定义网络
    echo [WARN]  此操作不可逆转！
    echo [WARN] ================================================
    echo.
    set "CONFIRM="
    set /p "CONFIRM=确认要删除所有数据吗？(输入 YES 确认): "
    if not "!CONFIRM!"=="YES" (
        echo [INFO] 已取消操作
        pause
        exit /b 0
    )

    echo.
    echo [INFO] 正在停止并移除所有容器、网络和数据卷...
    docker compose down -v --remove-orphans
    if errorlevel 1 (
        echo [ERROR] 清理失败！请手动检查: docker compose down -v
        pause
        exit /b 1
    )
    echo.
    echo [OK] 已彻底清理。所有数据已删除。
    echo [INFO] 重新部署请执行:  bash init-once.sh
) else (
    echo [INFO] 正在停止所有容器（数据卷保留）...
    docker compose down --remove-orphans
    if errorlevel 1 (
        echo [ERROR] 停止失败！
        pause
        exit /b 1
    )
    echo.
    echo [OK] 所有服务已停止。数据卷保留完好。
    echo [INFO] 重新启动:  start.bat
    echo [INFO] 彻底清理(含数据):  stop.bat --purge
)

echo.
echo [INFO] 资源占用摘要:
docker system df
echo.

pause
