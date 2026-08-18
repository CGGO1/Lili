@echo off
chcp 65001 >nul 2>&1
echo ============================================
echo   Docker Desktop GPU 支持检测与配置工具
echo   适用于 Docker Desktop 29.x + Windows
echo ============================================
echo.

:: ---------- 1. 检测 NVIDIA 驱动 ----------
echo [1/6] 检测 NVIDIA 驱动...
nvidia-smi >nul 2>&1
if %errorlevel% neq 0 (
    echo   [X] 未检测到 NVIDIA 驱动或 nvidia-smi 命令不可用
    echo       请先安装 NVIDIA Game Ready 驱动:
    echo       https://www.nvidia.com/Download/index.aspx
    echo.
    pause
    exit /b 1
)
for /f "tokens=2 delims=," %%a in ('nvidia-smi --query-gpu=name,driver_version,memory.total --format=csv,noheader 2^>nul') do (
    set "GPU_NAME=%%a"
)
for /f "tokens=3 delims=," %%a in ('nvidia-smi --query-gpu=name,driver_version,memory.total --format=csv,noheader 2^>nul') do (
    set "DRIVER_VER=%%a"
)
for /f "tokens=4 delims=," %%a in ('nvidia-smi --query-gpu=name,driver_version,memory.total --format=csv,noheader 2^>nul') do (
    set "VRAM_MB=%%a"
)
set /a VRAM_GB=%VRAM_MB% / 1024
echo   [OK] GPU: %GPU_NAME%
echo        驱动版本: %DRIVER_VER%
echo        显存: %VRAM_GB% GB
echo.

:: ---------- 2. 检测 WSL 状态 ----------
echo [2/6] 检测 WSL 状态...
wsl --status >nul 2>&1
if %errorlevel% neq 0 (
    echo   [X] WSL 未安装或版本过低
    echo       请在 PowerShell(管理员) 中执行: wsl --install
    echo.
    pause
    exit /b 1
)
for /f "tokens=*" %%a in ('wsl --version 2^>nul ^| findstr /i "WSL version"') do (
    echo   %%a
)

:: 检查默认发行版
for /f "tokens=* delims=" %%a in ('wsl -l -q 2^>nul') do (
    if defined WSL_DIST (
        set "WSL_DIST=%WSL_DIST%, %%a"
    ) else (
        set "WSL_DIST=%%a"
    )
)
if defined WSL_DIST (
    echo   已安装发行版: %WSL_DIST%
) else (
    echo   [!] 未检测到 WSL 发行版，建议安装 Ubuntu:
    echo       wsl --install -d Ubuntu-24.04
)
echo.

:: ---------- 3. 检测 WSL GPU 支持 ----------
echo [3/6] 检测 WSL GPU 支持...
wsl -- nvidia-smi >nul 2>&1
if %errorlevel% equ 0 (
    echo   [OK] WSL 内可访问 NVIDIA GPU
    wsl -- nvidia-smi --query-gpu=name,memory.total --format=csv,noheader 2>nul
) else (
    echo   [X] WSL 无法访问 GPU — 可能原因:
    echo       1. WSL 版本过低，需要 WSL 2.0+ (支持 GPU passthrough)
    echo          解决: 在 PowerShell(管理员) 执行 wsl --update
    echo       2. Windows 版本不支持 (需 Win10 21H2+ 或 Win11)
    echo       3. NVIDIA 驱动未正确安装到 WSL 层
)
echo.

:: ---------- 4. 检测 Docker Desktop 引擎状态 ----------
echo [4/6] 检测 Docker 引擎...
docker info >nul 2>&1
if %errorlevel% neq 0 (
    echo   [X] Docker 引擎未运行！请启动 Docker Desktop 应用
    echo.
    pause
    exit /b 1
)
echo   [OK] Docker 引擎运行中

:: 检测后端类型
for /f "tokens=*" %%a in ('docker info --format "{{.OperatingSystem}}" 2^>nul') do (
    echo   后端系统: %%a
)
echo.

:: ---------- 5. 检测 Docker GPU 可用性 ----------
echo [5/6] 检测 Docker GPU 运行时...
docker run --rm --gpus all nvidia/cuda:12.0-base-ubuntu20.04 nvidia-smi >nul 2>&1
if %errorlevel% equ 0 (
    echo   [OK] Docker GPU 运行时正常！容器内可访问 GPU
    docker run --rm --gpus all nvidia/cuda:12.0-base-ubuntu20.04 nvidia-smi --query-gpu=name,memory.total --format=csv,noheader 2>nul
) else (
    echo   [X] Docker 无法使用 GPU！
    echo.
    echo   ==========================================
    echo   开启方法 (Docker Desktop 29.x):
    echo   ==========================================
    echo.
    echo   方法 A — 通过设置界面:
    echo     1. 打开 Docker Desktop
    echo     2. 点击右上角齿轮图标 (Settings)
    echo     3. 左侧选择 "Resources" (资源)
    echo     4. 点击 "Advanced" (高级)
    echo     5. 找到 "Use GPU(s) with containers"
    echo        或 "Allow Docker to use your GPU(s)"
    echo        勾选它 ✓
    echo     6. 点击 "Apply ^& Restart"
    echo.
    echo   方法 B — 如果找不到上述选项 (新版界面):
    echo     1. Settings → General
    echo     2. 确认 "Use the WSL 2 based engine" 已勾选
    echo     3. Settings → Resources → Advanced
    echo     4. 查找 "GPU" 相关开关
    echo     5. 或者检查 Settings → Features in development
    echo        里是否有实验性 GPU 功能
    echo.
    echo   方法 C — 手动配置 (如果以上都没有):
    echo     1. 确保 WSL2 后端已启用
    echo     2. 确保 NVIDIA 驱动 ≥ 525.xx
    echo     3. 在 WSL 内安装 NVIDIA Container Toolkit:
    echo        wsl
    echo        curl -fsSL https://nvidia.github.io/libnvidia-container/gpgkey | sudo gpg --dearmor -o /usr/share/keyrings/nvidia-container-toolkit-keyring.gpg
    echo        curl -s -L https://nvidia.github.io/libnvidia-container/stable/deb/nvidia-container-toolkit.list | sed 's#deb https://#deb [signed-by=/usr/share/keyrings/nvidia-container-toolkit-keyring.gpg] https://#g' | sudo tee /etc/apt/sources.list.d/nvidia-container-toolkit.list
    echo        sudo apt-get update
    echo        sudo apt-get install -y nvidia-container-toolkit
    echo        sudo nvidia-ctk runtime configure --runtime=docker
    echo        sudo systemctl restart docker
    echo     4. 回到 Windows 重启 Docker Desktop
    echo.
)
echo.

:: ---------- 6. 总结 ----------
echo [6/6] ========== 检测完成 ==========
echo.
echo   下一步操作:
echo   1. 确保 Docker Desktop 已启动且引擎运行
echo   2. 按上述方法开启 GPU 支持
echo   3. 重新运行本脚本验证
echo   4. 验证通过后执行: cd docker ^&^& init-once.sh
echo.
pause
