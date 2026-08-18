package com.lili.rag.metrics.monitor.service;

import com.lili.rag.metrics.monitor.model.vo.VectorCollectionVO;
import io.milvus.client.MilvusServiceClient;
import io.milvus.grpc.DataType;
import io.milvus.grpc.DescribeCollectionResponse;
import io.milvus.grpc.FieldSchema;
import io.milvus.grpc.GetCollectionStatisticsResponse;
import io.milvus.grpc.KeyValuePair;
import io.milvus.grpc.ShowCollectionsResponse;
import io.milvus.param.collection.DescribeCollectionParam;
import io.milvus.param.collection.FlushParam;
import io.milvus.param.collection.GetCollectionStatisticsParam;
import io.milvus.param.collection.ShowCollectionsParam;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 通过 Milvus Java SDK 直接拉取向量库真实使用结果。
 * <p>
 * 全程使用 SDK 的 gRPC 原生响应类型（方法名由 proto 决定，跨小版本稳定），
 * 避免依赖易变的封装 Wrapper 类。
 * 任何单点失败都被顶层捕获，返回带 {@code message} 的降级结果而非 500。
 * </p>
 */
@Service
public class VectorMonitorServiceImpl implements VectorMonitorService {

    private final MilvusServiceClient milvusClient;

    public VectorMonitorServiceImpl(MilvusServiceClient milvusClient) {
        this.milvusClient = milvusClient;
    }

    @Override
    public List<VectorCollectionVO> listCollections() {
        List<VectorCollectionVO> result = new ArrayList<>();
        try {
            ShowCollectionsResponse show = milvusClient
                    .showCollections(ShowCollectionsParam.newBuilder().build()).getData();
            List<String> names = show.getCollectionNamesList();
            if (names == null) { return result; }
            for (String name : names) {
                result.add(describe(name));
            }
        } catch (Exception e) {
            result.add(new VectorCollectionVO("(无法连接 Milvus)", null, null, null, null,
                    "探活失败：" + e.getMessage()));
        }
        return result;
    }

    private VectorCollectionVO describe(String name) {
        Long rowCount = null;
        Integer dimension = null;
        String msg = null;
        try {
            // Milvus 的 get_collection_stats 只统计「已封口(sealed)」段，
            // 新插入数据落在「增长段(growing)」里不会被计入，导致监控长期显示 0。
            // 统计前先 flush 一次把增长段封口，row_count 才是真实实体数。
            milvusClient.flush(FlushParam.newBuilder().withCollectionNames(Collections.singletonList(name)).build());
            GetCollectionStatisticsResponse stats = milvusClient
                    .getCollectionStatistics(GetCollectionStatisticsParam.newBuilder()
                            .withCollectionName(name).build()).getData();
            for (KeyValuePair kv : stats.getStatsList()) {
                if ("row_count".equals(kv.getKey())) {
                    try { rowCount = Long.parseLong(kv.getValue()); } catch (NumberFormatException ignored) {}
                }
            }
        } catch (Exception e) {
            msg = "统计失败：" + e.getMessage();
        }
        try {
            DescribeCollectionResponse desc = milvusClient
                    .describeCollection(DescribeCollectionParam.newBuilder()
                            .withCollectionName(name).build()).getData();
            for (FieldSchema field : desc.getSchema().getFieldsList()) {
                DataType dt = field.getDataType();
                if (dt == DataType.FloatVector || dt == DataType.BinaryVector
                        || dt == DataType.Float16Vector || dt == DataType.BFloat16Vector) {
                    // milvus-sdk 2.5.x 的 FieldSchema 无 getDimension()，
                    // 维度存放在 type_params 的 "dim" 键中（如 dim=1024）
                    for (KeyValuePair kv : field.getTypeParamsList()) {
                        if ("dim".equals(kv.getKey())) {
                            try {
                                int dim = Integer.parseInt(kv.getValue());
                                if (dim > 0) {
                                    dimension = dim;
                                    break;
                                }
                            } catch (NumberFormatException ignored) {
                                // 非法 dim 值跳过
                            }
                        }
                    }
                    if (dimension != null && dimension > 0) {
                        break;
                    }
                }
            }
        } catch (Exception ignored) { /* 描述失败不阻断 */ }
        return new VectorCollectionVO(name, rowCount, dimension, null, null, msg);
    }
}
