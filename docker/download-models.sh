#!/usr/bin/env bash
# =============================================================================
# TEI 模型权重预下载脚本（直接写入 docker 卷）
# =============================================================================
# 背景说明：
#   TEI (text-embeddings-inference) 启动时会自行从 huggingface.co 拉取模型。
#   国内环境有两个坑：
#     1. huggingface.co 无法直连 —— 容器报 "Connection refused"；因
#        restart: unless-stopped 而无限重启，表现为「等待服务加载模型」永不结束。
#     2. 换 hf-mirror.com 镜像站仍失败 —— 该站 307 重定向后的响应不带
#        Content-Range 头，而 TEI 下载器（hf-hub crate）强制要求该头，
#        报 "Header content-range is missing"。
#
#   因此改为从 ModelScope（国内，实测约 8 MB/s，比 hf-mirror 快约 7 倍）下载，
#   写入 teidata 卷，再让 TEI 以本地路径加载 —— docker-compose.yml 中
#   MODEL_ID 已指向 /data/bge-m3 与 /data/bge-reranker-v2-m3。
#
#   下载在一次性 alpine 容器内完成、直接落到卷里：既省去宿主机中转拷贝，
#   也规避了部分受限环境下宿主机写文件被拒（curl "(23) client returned
#   ERROR on write"）的问题。
#
# 用法：
#   bash download-models.sh          # 下载缺失的模型文件
#   FORCE=1 bash download-models.sh  # 忽略已存在文件，强制重下
#
# 幂等：已存在且大小合理的文件会跳过，可安全重复执行、断点续跑。
# =============================================================================
set -uo pipefail

HELPER_IMAGE="${HELPER_IMAGE:-alpine:latest}"
FORCE="${FORCE:-0}"

# docker compose 会给卷名加项目前缀（项目名默认取 compose 文件所在目录名），
# 例如 docker-compose.yml 里声明的 teidata，实际创建出来叫 docker_teidata。
# 这里解析出真实卷名，避免下载到了错误的卷、容器里却看不到文件。
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
resolve_volume() {
    if [ -n "${TEI_VOLUME:-}" ]; then
        echo "$TEI_VOLUME"; return
    fi
    local proj
    proj="${COMPOSE_PROJECT_NAME:-$(basename "$SCRIPT_DIR")}"
    # 规范化：compose 项目名会转小写并去掉非字母数字下划线短横的字符
    proj="$(echo "$proj" | tr '[:upper:]' '[:lower:]' | tr -cd 'a-z0-9_-')"
    if docker volume inspect "${proj}_teidata" &>/dev/null; then
        echo "${proj}_teidata"
    elif docker volume inspect "teidata" &>/dev/null; then
        echo "teidata"
    else
        echo "${proj}_teidata"
    fi
}
VOLUME_NAME="$(resolve_volume)"

RED='\033[0;31m'; GREEN='\033[0;32m'; BLUE='\033[0;34m'; NC='\033[0m'
log_info() { echo -e "${BLUE}[INFO]${NC} $*"; }
log_ok()   { echo -e "${GREEN}[ OK ]${NC} $*"; }
log_err()  { echo -e "${RED}[FAIL]${NC} $*"; }

if ! docker info &>/dev/null; then
    log_err "Docker 引擎未运行，请先启动 Docker"
    exit 1
fi

log_info "目标卷: $VOLUME_NAME"
docker volume create "$VOLUME_NAME" >/dev/null 2>&1

# -----------------------------------------------------------------------------
# 在容器内执行下载：alpine 自带 busybox wget，支持 https
# -----------------------------------------------------------------------------
docker run --rm -i \
    -e FORCE="$FORCE" \
    -v "$VOLUME_NAME:/data" \
    "$HELPER_IMAGE" sh -s <<'INNER_SCRIPT'
set -u

MS_API="https://www.modelscope.cn/api/v1/models"
FAILED=0

# fetch <repo> <文件相对路径> <目标目录> <最小合理字节数>
fetch() {
    repo="$1"; file="$2"; dest="$3"; minsize="$4"
    out="$dest/$file"
    mkdir -p "$(dirname "$out")"

    if [ "${FORCE:-0}" != "1" ] && [ -f "$out" ]; then
        cur=$(wc -c < "$out" 2>/dev/null || echo 0)
        if [ "$cur" -ge "$minsize" ]; then
            echo "[skip] $file (已存在, $((cur / 1024)) KB)"
            return 0
        fi
    fi

    echo "[get ] $repo/$file ..."
    if ! wget -q -T 60 -t 3 -O "$out" \
              "$MS_API/$repo/repo?Revision=master&FilePath=$file"; then
        echo "[FAIL] $file 网络请求失败"
        rm -f "$out"
        FAILED=1
        return 1
    fi

    sz=$(wc -c < "$out" 2>/dev/null || echo 0)
    if [ "$sz" -lt "$minsize" ]; then
        echo "[FAIL] $file 大小异常 ($sz 字节 < 期望 $minsize)，可能是错误页"
        rm -f "$out"
        FAILED=1
        return 1
    fi

    if [ "$sz" -ge 1048576 ]; then
        echo "[ ok ] $file  ($((sz / 1048576)) MB)"
    else
        echo "[ ok ] $file  ($((sz / 1024)) KB)"
    fi
}

echo "########## 1/2  BAAI/bge-m3 (Embedding) ##########"
EMB=/data/bge-m3
# 注意：bge-m3 仓库只提供 pytorch_model.bin，没有 model.safetensors
fetch BAAI/bge-m3 config.json                      "$EMB" 100
fetch BAAI/bge-m3 tokenizer.json                   "$EMB" 100000
fetch BAAI/bge-m3 tokenizer_config.json            "$EMB" 100
fetch BAAI/bge-m3 special_tokens_map.json          "$EMB" 100
fetch BAAI/bge-m3 sentencepiece.bpe.model          "$EMB" 100000
fetch BAAI/bge-m3 sentence_bert_config.json        "$EMB" 20
fetch BAAI/bge-m3 config_sentence_transformers.json "$EMB" 20
fetch BAAI/bge-m3 modules.json                     "$EMB" 20
fetch BAAI/bge-m3 1_Pooling/config.json            "$EMB" 20
fetch BAAI/bge-m3 pytorch_model.bin                "$EMB" 2000000000

echo ""
echo "########## 2/2  BAAI/bge-reranker-v2-m3 (Reranker) ##########"
RER=/data/bge-reranker-v2-m3
fetch BAAI/bge-reranker-v2-m3 config.json             "$RER" 100
fetch BAAI/bge-reranker-v2-m3 tokenizer.json          "$RER" 100000
fetch BAAI/bge-reranker-v2-m3 tokenizer_config.json   "$RER" 100
fetch BAAI/bge-reranker-v2-m3 special_tokens_map.json "$RER" 100
fetch BAAI/bge-reranker-v2-m3 sentencepiece.bpe.model "$RER" 100000
fetch BAAI/bge-reranker-v2-m3 model.safetensors       "$RER" 2000000000

echo ""
echo "########## 卷内容 ##########"
du -sh /data/bge-m3 /data/bge-reranker-v2-m3 2>/dev/null

exit $FAILED
INNER_SCRIPT

RC=$?

echo ""
if [ "$RC" -eq 0 ]; then
    log_ok "模型已就绪。现在可以启动 TEI 服务："
    echo "    docker compose up -d tei-embedding tei-reranker"
else
    log_err "部分文件下载失败。请检查网络后重跑本脚本（已完成的文件会自动跳过）。"
fi

exit "$RC"
