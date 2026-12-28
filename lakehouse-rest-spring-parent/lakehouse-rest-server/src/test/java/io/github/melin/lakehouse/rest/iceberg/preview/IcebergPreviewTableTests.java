package io.github.melin.lakehouse.rest.iceberg.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.melin.lakehouse.rest.preview.PreviewChunk;
import io.github.melin.lakehouse.rest.preview.PreviewColumn;
import io.github.melin.lakehouse.rest.preview.PreviewColumn.Kind;
import io.github.melin.lakehouse.rest.preview.PreviewTable;
import io.github.melin.lakehouse.rest.support.ApiException;
import java.util.List;
import java.util.Map;
import org.apache.iceberg.PartitionSpec;
import org.apache.iceberg.Schema;
import org.apache.iceberg.TableMetadata;
import org.apache.iceberg.types.Types;
import org.junit.jupiter.api.Test;

/**
 * 同时覆盖纯元数据场景和真实本地文件读取。
 */
class IcebergPreviewTableTests {

    private static final Schema SCHEMA = new Schema(
            Types.NestedField.required(1, "id", Types.LongType.get()),
            Types.NestedField.optional(2, "name", Types.StringType.get()),
            Types.NestedField.optional(3, "ts", Types.TimestampType.withZone()));

    @Test
    void columnsDescribeTypeKindAndThePartitionFlag() {
        IcebergPreviewTable table = table(PartitionSpec.builderFor(SCHEMA).day("ts").build());

        List<PreviewColumn> columns = table.columns();

        assertEquals(List.of("id", "name", "ts"),
                columns.stream().map(PreviewColumn::name).toList());
        PreviewColumn id = columns.get(0);
        assertEquals(Kind.NUMBER, id.kind());
        assertEquals("long NOT NULL", id.type(), "必填列要带 NOT NULL 后缀，否则界面看不出能不能为空");
        assertFalse(id.partition());
        assertEquals(Kind.TEXT, columns.get(1).kind());
        PreviewColumn ts = columns.get(2);
        assertEquals(Kind.TEMPORAL, ts.kind(),
                "timestamptz 与 timestamp 是同一个 TypeID，带不带时区都该是时间类型");
        assertTrue(ts.partition(), "day(ts) 的分区源列是 ts，它该被标成分区列");
        assertEquals("timestamptz", ts.type());
    }

    @Test
    void partitionFieldsUseTheSourceColumnNameNotTheSpecFieldName() {
        IcebergPreviewTable table = table(PartitionSpec.builderFor(SCHEMA).day("ts").build());

        // 元数据里这个分区字段叫 ts_day；对外必须是 ts + 变换名，否则前端没法把它当列看
        assertEquals(List.of("ts"), table.partitionFields());
        assertEquals(Map.of("ts", "day"), table.partitionTransforms());
    }

    @Test
    void unpartitionedTableExposesNothingToSelect() {
        IcebergPreviewTable table = table(PartitionSpec.unpartitioned());

        assertEquals(List.of(), table.partitionFields());
        assertEquals(Map.of(), table.partitionTransforms());
        assertEquals(List.of(), table.partitions());
        assertEquals(0, table.totalFiles());
        assertTrue(table.snapshotFiles().isEmpty());
        assertEquals(0, table.countFiles(List.of()));
    }

    @Test
    void aTableWithoutSnapshotsReportsNullSnapshotIds() {
        IcebergPreviewTable table = table(PartitionSpec.unpartitioned());

        assertNull(table.snapshotId(), "还没写过数据的表没有快照，如实回 null 而不是 0");
        assertNull(table.latestSnapshotId());
        assertEquals("Iceberg", table.formatLabel());
    }

    @Test
    void anExpiredOrWrongSnapshotIsA404() {
        ApiException exception = assertThrows(ApiException.class,
                () -> new IcebergPreviewTable(null, "cat", metadata(PartitionSpec.unpartitioned()),
                        "orders", 42L));

        assertEquals(404, exception.getStatus());
        // 消息是上游那句中性的 "The given snapshot does not exist"；是哪个快照在资源字段上
        assertEquals("42", exception.getResourceName());
    }

    @Test
    void readingAnEmptyTableIsExhaustedInsteadOfAnError() {
        IcebergPreviewTable table = table(PartitionSpec.unpartitioned());

        PreviewChunk chunk = table.read(new PreviewTable.ReadSpec(
                new int[] {0}, 1, List.of(), List.of(), 0, 0, 10, 8, 64L * 1024 * 1024, 0));

        assertTrue(chunk.exhausted(), "没有文件就是读完了，不该给「加载更多」");
        assertEquals(List.of(), chunk.rows());
        assertEquals(0, chunk.filesRead());
        assertEquals(0, chunk.nextSplitOffset(), "没有下一页时 nextSplitOffset 指向末尾（这里是 0）");
    }

    // ------------------------------------------------------------------ 夹具

    /**
     * 一张只有元数据、没有任何快照的表。
     *
     * <p>{@code fileAccess} 传 null：本文件里所有断言都不碰数据文件，而分区枚举在
     * 零个 manifest 时也不会去打开存储。真去读了会立刻 NPE——那正是我想要的信号
     * （说明"枚举分区只需要元数据"这条假设不成立）。
     */
    private static IcebergPreviewTable table(PartitionSpec spec) {
        return new IcebergPreviewTable(null, "cat", metadata(spec), "orders", null);
    }

    private static TableMetadata metadata(PartitionSpec spec) {
        return TableMetadata.newTableMetadata(SCHEMA, spec, "file:///tmp/warehouse/db/orders",
                Map.of("format-version", "2"));
    }

    @Test
    void realParquetProjectionNullAndContinuation(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        var tables = new org.apache.iceberg.hadoop.HadoopTables(new org.apache.hadoop.conf.Configuration());
        var live = tables.create(SCHEMA, dir.resolve("live").toUri().toString());
        var output = live.io().newOutputFile(dir.resolve("live/rows.parquet").toUri().toString());
        var writer = org.apache.iceberg.parquet.Parquet.write(output).schema(SCHEMA)
                .createWriterFunc(org.apache.iceberg.data.parquet.GenericParquetWriter::create)
                .<org.apache.iceberg.data.Record>build();
        try (writer) {
            for (long id = 1; id <= 2; id++) {
                var row = org.apache.iceberg.data.GenericRecord.create(SCHEMA);
                row.setField("id", id);
                row.setField("name", id == 1 ? "alpha" : null);
                writer.add(row);
            }
        }
        live.newAppend().appendFile(org.apache.iceberg.DataFiles.builder(live.spec())
                .withPath(output.location()).withFileSizeInBytes(writer.length()).withMetrics(writer.metrics()).build()).commit();
        var repo = org.mockito.Mockito.mock(io.github.melin.lakehouse.rest.domain.repo.CatalogRepository.class);
        org.mockito.Mockito.when(repo.findById("cat")).thenReturn(java.util.Optional.of(
                new io.github.melin.lakehouse.rest.domain.entity.CatalogEntity()));
        var factory = org.mockito.Mockito.mock(io.github.melin.lakehouse.rest.service.StorageFileIoFactory.class);
        org.mockito.Mockito.when(factory.open(org.mockito.Mockito.any(), org.mockito.Mockito.any()))
                .thenReturn(org.apache.paimon.fs.local.LocalFileIO.create());
        var access = new io.github.melin.lakehouse.rest.service.StorageFileAccess(repo, factory);
        var operations = ((org.apache.iceberg.BaseTable) live).operations();
        var reader = new IcebergPreviewTable(access, "cat", operations.current(), "live", null);
        var outside = new io.github.melin.lakehouse.rest.preview.PreviewFilters.Compiled(0, "gt", 2, Kind.NUMBER);
        var skipped = reader.read(new PreviewTable.ReadSpec(new int[] {0}, 1, List.of(outside), List.of(),
                0, 0, 10, 8, 64000000L, 0));
        assertEquals(0, skipped.filesRead());
        assertTrue(skipped.exhausted());
        var partial = reader.read(new PreviewTable.ReadSpec(new int[] {0}, 1, List.of(), List.of(),
                0, 0, 10, 8, 64000000L, 1));
        assertTrue(partial.timedOut());
        assertEquals(List.of(List.of(1L)), partial.rows());
        var resumed = reader.read(new PreviewTable.ReadSpec(new int[] {0}, 1, List.of(), List.of(),
                partial.nextSplitOffset(), partial.nextSplitRows(), 10, 8, 64000000L, 0));
        assertEquals(List.of(List.of(2L)), resumed.rows());
        var original = live.currentSnapshot().snapshotId();
        var update = live.updateSchema().renameColumn("name", "renamed");
        for (int i = 0; i < 40; i++) {
            update.addColumn("extra_" + i, Types.StringType.get());
        }
        update.commit();
        var wide = new IcebergPreviewTable(access, "cat", operations.current(), "live", null);
        assertEquals(43, wide.columns().size());
        assertEquals(List.of(List.of("alpha", 1L)), wide.read(new PreviewTable.ReadSpec(
                new int[]{1, 0}, 2, List.of(), List.of(), 0, 0, 1, 8, 64000000L, 0)).rows());
        var historical = new IcebergPreviewTable(access, "cat", operations.current(), "live", original);
        assertTrue(historical.historicalSchema());
        assertEquals("name", historical.columns().get(1).name());
        assertEquals(List.of(List.of("alpha")), historical.read(new PreviewTable.ReadSpec(
                new int[]{1}, 1, List.of(), List.of(), 0, 0, 1, 8, 64000000L, 0)).rows());
        var page = reader.read(new PreviewTable.ReadSpec(new int[] {1, 0}, 2, List.of(), List.of(),
                0, 0, 1, 8, 64000000L, 0));
        assertEquals(List.of(List.of("alpha", 1L)), page.rows());
        assertFalse(page.exhausted());
        var next = reader.read(new PreviewTable.ReadSpec(new int[] {1, 0}, 2, List.of(), List.of(),
                page.nextSplitOffset(), page.nextSplitRows(), 1, 8, 64000000L, 0));
        assertEquals(List.of(java.util.Arrays.asList(null, 2L)), next.rows());
        assertTrue(next.exhausted());
        var filter = new io.github.melin.lakehouse.rest.preview.PreviewFilters.Compiled(1, "eq", "alpha", Kind.TEXT);
        var selected = reader.read(new PreviewTable.ReadSpec(new int[] {0, 1}, 1, List.of(filter), List.of(),
                0, 0, 10, 8, 64000000L, 0));
        assertEquals(List.of(List.of(1L)), selected.rows());
        // 同一个文件在没有上下界的清单中必须打开，不能把统计缺失理解成无匹配行。
        var plain = tables.create(SCHEMA, dir.resolve("plain").toUri().toString());
        var copy = java.nio.file.Files.copy(dir.resolve("live/rows.parquet"), dir.resolve("plain/rows.parquet"));
        var io = new IcebergPreviewFileIo(access, "cat", live.location());
        assertThrows(ApiException.class, () -> io.newInputFile(copy.toUri().toString()));
        assertThrows(ApiException.class, () -> io.newInputFile(copy.toUri().toString(), writer.length()));
        plain.newAppend().appendFile(org.apache.iceberg.DataFiles.builder(plain.spec())
                .withPath(copy.toUri().toString()).withFileSizeInBytes(writer.length()).withRecordCount(2).build()).commit();
        var baseline = new IcebergPreviewTable(access, "cat",
                ((org.apache.iceberg.BaseTable) plain).operations().current(), "plain", null);
        var bound = new io.github.melin.lakehouse.rest.preview.PreviewFilters.Compiled(0, "ge", 2, Kind.NUMBER);
        for (var condition : List.of(outside, bound)) {
            var request = new PreviewTable.ReadSpec(new int[]{0}, 1, List.of(condition), List.of(),
                    0, 0, 10, 8, 64000000L, 0);
            var expected = baseline.read(request);
            assertEquals(1, expected.filesRead());
            assertEquals(expected.rows(), reader.read(request).rows());
        }
        assertEquals(List.of(Kind.NUMBER, Kind.TEXT, Kind.TEMPORAL),
                reader.columns().stream().map(PreviewColumn::kind).toList());
    }
}
