# ============================================================
#  Elasticsearch 8.17.0 + IK 中文分词器 自定义镜像
#  构建:  docker build -t lili-es-ik:8.17.0 -f es/Dockerfile .
# ============================================================
FROM elasticsearch:8.17.0

# 安装 IK 分词器 (版本必须与 ES 版本严格一致)
RUN elasticsearch-plugin install --batch \
    https://release.infinilabs.com/analysis-ik/stable/elasticsearch-analysis-ik-8.17.0.zip

# 复制自定义词典 (可选)
# COPY es/plugins/ik/custom/ /usr/share/elasticsearch/plugins/analysis-ik/custom/
