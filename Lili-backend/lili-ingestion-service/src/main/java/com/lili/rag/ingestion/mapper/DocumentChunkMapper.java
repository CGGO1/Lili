package com.lili.rag.ingestion.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lili.rag.ingestion.model.entity.DocumentChunkEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 文档切片 Mapper 接口，继承 MyBatis-Plus BaseMapper 获得通用 CRUD 能力。
 * <p>
 * 提供对 document_chunks 表的 CRUD 操作，包括按文档 ID 查询、
 * 删除旧切片和批量插入等功能。切片数据用于向量检索和全文搜索。
 * </p>
 *
 * @author Lili-RAG Team
 * @since 1.0.0
 */
@Mapper
public interface DocumentChunkMapper extends BaseMapper<DocumentChunkEntity> {


    /**
     * 批量插入文档切片数据。
     *
     * @param chunks
     * @return
     */
    int insertBatch(@Param("chunks") List<DocumentChunkEntity> chunks);

    /**
     * 删除指定文档的所有切片记录。
     *
     * @param documentId 文档 ID
     * @return 影响行数
     */
    int deleteByDocumentId(@Param("documentId") Long documentId);

    /**
     * 查询指定文档的所有切片列表。
     *
     * @param documentId 文档 ID
     * @return 切片实体列表
     */
    List<DocumentChunkEntity> selectByDocumentId(@Param("documentId") Long documentId);

    /**
     * 查询指定文档中状态为 READY 且未软删除的活跃切片列表。
     *
     * @param groupId    群组 ID
     * @param documentId 文档 ID
     * @return 切片实体列表
     */
    List<DocumentChunkEntity> selectReadyActiveChunksByDocumentId(
            @Param("groupId") Long groupId,
            @Param("documentId") Long documentId
    );

    /**
     * 按切片 ID 批量查询 READY 状态的活跃切片。
     *
     * @param groupId  群组 ID
     * @param chunkIds 切片 ID 列表
     * @return 切片数据列表（Map 格式）
     */
    List<Map<String, Object>> selectReadyActiveChunksByIds(
            @Param("groupId") Long groupId,
            @Param("chunkIds") List<Long> chunkIds
    );

    /**
     * 按切片 ID 批量查询 QA 就绪状态的切片。
     *
     * @param groupId  群组 ID
     * @param chunkIds 切片 ID 列表
     * @return 切片数据列表（Map 格式）
     */
    List<Map<String, Object>> selectQaReadyChunksByIds(
            @Param("groupId") Long groupId,
            @Param("chunkIds") List<Long> chunkIds
    );

    /**
     * 查询群组下所有出现过切片的文档 ID（去重）。
     * <p>
     * 用于消费群组删除事件：Milvus 向量与 ES 索引只能按 documentId 维度清理，
     * 而事件只携带 groupId，需要先从本服务自己的 {@code document_chunks} 表反查文档集合。
     * 这里刻意不加 {@code deleted} 过滤——软删除的切片同样残留向量与索引，必须一并清掉。
     * </p>
     *
     * @param groupId 群组 ID
     * @return 文档 ID 列表，无数据时返回空列表
     */
    @Select("SELECT DISTINCT document_id FROM document_chunks WHERE group_id = #{groupId}")
    List<Long> selectDistinctDocumentIdsByGroupId(@Param("groupId") Long groupId);
}
