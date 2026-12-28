// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.paimon.dto;

import java.util.List;

/**
 * Paimon 索引（全局索引 / 删除向量等）相关 DTO。
 *
 * <p>数据直接来自 Paimon 2.1 的 {@code $table_indexes} 系统表（{@code TableIndexesTable}），
 * 通过 Paimon Java SDK 读取、不依赖 Spark。每一行对应一个索引文件，粒度与系统表一致：
 * 一张表上同一个逻辑索引（如某字段上的全局索引）在多个 bucket / 分区下会产生多行，
 * 这里不做聚合，原样返回，便于前端按需汇总展示。
 *
 * <p>列定义见 {@code TableIndexesTable.TABLE_TYPE}：
 * partition、bucket、index_type、file_name、file_size、row_count、
 * dv_ranges、row_range_start、row_range_end、index_field_id、index_field_name。
 */
public final class IndexDtos {

    private IndexDtos() {
    }

    /**
     * 单个索引文件条目。
     *
     * @param indexType      索引类型（例如 {@code global_indices}；删除向量标记为 {@code deletion_vectors}）
     * @param indexFieldName 被索引的字段名（仅全局索引有值；删除向量为 {@code null}）
     * @param indexFieldId   被索引字段的 id（仅全局索引有值；删除向量为 {@code null}）
     * @param partition      分区值字符串（无分区表为 {@code null}）
     * @param bucket         bucket 号
     * @param fileName       索引文件名
     * @param fileSize       索引文件大小（字节）
     * @param rowCount       该索引覆盖的行数
     * @param rowRangeStart  该索引覆盖的 row-id 下界（仅全局索引有值）
     * @param rowRangeEnd    该索引覆盖的 row-id 上界（仅全局索引有值）
     */
    public record IndexInfo(
            String indexType,
            String indexFieldName,
            Integer indexFieldId,
            String partition,
            int bucket,
            String fileName,
            long fileSize,
            long rowCount,
            Long rowRangeStart,
            Long rowRangeEnd) {
    }

    /**
     * 索引列表。
     *
     * <p>{@code indexes} 为系统表当前快照下的全部索引文件条目；该表尚未建立任何索引时
     * 返回空列表（不是 404）。
     */
    public record ListTableIndexesResponse(List<IndexInfo> indexes) {
    }
}
