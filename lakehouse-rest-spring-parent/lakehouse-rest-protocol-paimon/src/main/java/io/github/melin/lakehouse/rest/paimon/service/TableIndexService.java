// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.paimon.service;

import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.paimon.dto.IndexDtos;
import io.github.melin.lakehouse.rest.service.StorageFileIoFactory;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.ResourceType;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.apache.paimon.data.InternalRow;
import org.apache.paimon.fs.FileIO;
import org.apache.paimon.fs.Path;
import org.apache.paimon.reader.RecordReader;
import org.apache.paimon.table.FileStoreTable;
import org.apache.paimon.table.FileStoreTableFactory;
import org.apache.paimon.table.source.Split;
import org.apache.paimon.table.system.TableIndexesTable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 读取 Paimon 表的索引元数据（全局索引 / 删除向量等），来自 {@code $table_indexes} 系统表。
 *
 * <p><b>不依赖 Spark。</b>直接用 Paimon Java SDK 按表的物理路径打开 {@link FileStoreTable}，
 * 再构造 {@link TableIndexesTable} 读取索引清单——与数据预览（{@code PaimonPreviewTableFactory}）
 * 是同一套「按路径 + StorageFileIoFactory 凭据」的开表方式，而不是走 catalog 或起一个
 * 计算引擎。理由与预览一致：本工程允许外部表 / 多级 namespace / register 表，按路径打开
 * 才能一视同仁；而索引元数据是表目录下的 manifest 派生出来的，本就该由服务端就地读取。
 *
 * <p><b>每一行对应一个索引文件。</b>系统表以「索引文件」为粒度，因此一张表上的一个逻辑索引
 * （例如某字段上的全局索引）在多个 bucket / 分区下可能有多行；这里不做聚合，原样返回，
 * 由前端按 {@code indexType} + {@code indexFieldName} 汇总展示。表还没有任何索引时返回空列表。
 *
 * <p>读取链路与 {@code PaimonPreviewTable} 同构：
 * {@code newScan().plan().splits()} → {@code newRead().createReader(split)} → 逐行映射。
 */
@Service
@RequiredArgsConstructor
public class TableIndexService {

    private static final Logger log = LoggerFactory.getLogger(TableIndexService.class);

    private final TableLookup tableLookup;
    private final CatalogRepository catalogRepository;
    private final StorageFileIoFactory fileIoFactory;

    /** 读取一张表上当前生效的全部索引文件条目。 */
    @Transactional(readOnly = true)
    public IndexDtos.ListTableIndexesResponse listIndexes(String prefix, String database, String table) {
        TableEntity target = tableLookup.requireTable(prefix, database, table);
        CatalogEntity catalog = catalogRepository.findById(target.getCatalogId())
                .orElseThrow(() -> ApiException.managementNotExist(ResourceType.CATALOG, prefix));

        String path = target.getPath();
        if (path == null || path.isBlank()) {
            throw ApiException.badRequest("Table '" + target.getName() + "' has no path recorded, "
                    + "so there is nothing to read; the path is written when the table is created");
        }

        Map<String, String> options = fileIoFactory.optionsFor(catalog, target.getId(), path);
        FileIO fileIO;
        try {
            fileIO = fileIoFactory.open(new Path(path), options);
        } catch (IOException exception) {
            throw new IllegalStateException("cannot access the storage of table '"
                    + target.getName() + "': " + exception.getMessage(), exception);
        }

        FileStoreTable fileStoreTable;
        try {
            fileStoreTable = FileStoreTableFactory.create(fileIO, new Path(path));
        } catch (RuntimeException exception) {
            // 最常见的是 schema 文件缺失（外部表还没物化）：这是「这张表还不完整」，不是服务端故障
            log.debug("cannot open paimon table {} at {}", target.getName(), path, exception);
            throw ApiException.badRequest("Cannot open table '" + target.getName()
                    + "' at " + path + ": " + exception.getMessage()
                    + " (the directory may be missing its schema/schema-<n> file; check the files tab)");
        }

        try {
            TableIndexesTable indexTable = new TableIndexesTable(fileStoreTable);
            List<Split> splits = indexTable.newScan().plan().splits();
            List<IndexDtos.IndexInfo> indexes = new ArrayList<>();
            for (Split split : splits) {
                try (RecordReader<InternalRow> reader = indexTable.newRead().createReader(split)) {
                    RecordReader.RecordIterator<InternalRow> batch;
                    while ((batch = reader.readBatch()) != null) {
                        InternalRow row;
                        while ((row = batch.next()) != null) {
                            indexes.add(toIndexInfo(row));
                        }
                        batch.releaseBatch();
                    }
                } catch (IOException exception) {
                    // 读索引系统表时存储层可能抛 IOException（含 reader.close()），
                    // 它属于「这张表读不出来」，不是服务端故障——转成 400 让用户去查文件 Tab。
                    throw ApiException.badRequest("Cannot read indexes of table '" + target.getName()
                            + "': " + exception.getMessage());
                }
            }
            return new IndexDtos.ListTableIndexesResponse(indexes);
        } catch (RuntimeException exception) {
            log.warn("failed to read table_indexes for table {} at {}: {}",
                    target.getName(), path, exception.getMessage());
            throw ApiException.badRequest("Cannot read indexes of table '" + target.getName()
                    + "': " + exception.getMessage());
        }
    }

    /** 把系统表的一行映射成 {@link IndexDtos.IndexInfo}。列序与 {@code TableIndexesTable.TABLE_TYPE} 一致。 */
    private static IndexDtos.IndexInfo toIndexInfo(InternalRow row) {
        String partition = row.isNullAt(0) ? null : row.getString(0).toString();
        int bucket = row.getInt(1);
        String indexType = row.getString(2).toString();
        String fileName = row.getString(3).toString();
        long fileSize = row.getLong(4);
        long rowCount = row.getLong(5);
        Long rowRangeStart = row.isNullAt(7) ? null : row.getLong(7);
        Long rowRangeEnd = row.isNullAt(8) ? null : row.getLong(8);
        Integer indexFieldId = row.isNullAt(9) ? null : row.getInt(9);
        String indexFieldName = row.isNullAt(10) ? null : row.getString(10).toString();
        return new IndexDtos.IndexInfo(indexType, indexFieldName, indexFieldId, partition, bucket,
                fileName, fileSize, rowCount, rowRangeStart, rowRangeEnd);
    }
}
