// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.lance.preview;

import io.github.melin.lakehouse.rest.preview.PartitionSlice;
import io.github.melin.lakehouse.rest.preview.PreviewChunk;
import io.github.melin.lakehouse.rest.preview.PreviewColumn;
import io.github.melin.lakehouse.rest.preview.PreviewFilters;
import io.github.melin.lakehouse.rest.preview.PreviewTable;
import io.github.melin.lakehouse.rest.preview.PreviewValues;
import io.github.melin.lakehouse.rest.support.ApiException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.apache.arrow.vector.DateDayVector;
import org.apache.arrow.vector.FieldVector;
import org.apache.arrow.vector.types.pojo.Field;
import org.apache.arrow.vector.util.Text;
import org.lance.Dataset;
import org.lance.Fragment;
import org.lance.ipc.ScanOptions;

/** 固定 manifest，游标记录分片序号和已消费的可读行数（过滤前、应用删除向量后）。 */
final class LancePreviewTable implements PreviewTable {
    private final Dataset dataset;
    private final List<Fragment> fragments;
    private final List<PreviewColumn> columns;
    private final Long version;
    private final Long latest;
    private final boolean changed;
    private final Path data;
    private final int files;

    LancePreviewTable(Dataset dataset, Path root, long version, long latest, boolean changed) throws IOException {
        this.dataset = dataset;
        this.version = version;
        this.latest = latest;
        this.changed = changed;
        columns = dataset.getSchema().getFields().stream().map(LancePreviewTable::column).toList();
        fragments = dataset.getFragments();
        data = root.resolve("data");
        files = fragments.stream().mapToInt(fragment -> fragment.metadata().getFiles().size()).sum();
    }

    // 只探测本页将要打开的分片，避免翻第一页就对全表数据文件做 stat。
    private long fragmentSize(Fragment fragment) throws IOException {
        long bytes = 0;
        for (var file : fragment.metadata().getFiles()) {
            Path path = data.resolve(file.getPath()).normalize();
            if (file.getBaseId().isPresent() || !path.startsWith(data) || !path.toRealPath().startsWith(data)) {
                throw LancePreviewTableFactory.invalid();
            }
            bytes = Math.addExact(bytes, Files.size(path));
        }
        return bytes;
    }

    @Override
    public List<SnapshotFile> snapshotFiles() {
        throw ApiException.badRequest("Lance versions do not expose snapshot files");
    }

    private static PreviewColumn column(Field field) {
        var type = field.getType();
        var kind = switch (type.getTypeID()) {
            case Int, FloatingPoint, Decimal -> PreviewColumn.Kind.NUMBER;
            case Utf8, LargeUtf8 -> PreviewColumn.Kind.TEXT;
            case Bool -> PreviewColumn.Kind.BOOLEAN;
            case Date, Timestamp -> PreviewColumn.Kind.TEMPORAL;
            case Binary, LargeBinary, FixedSizeBinary -> PreviewColumn.Kind.BINARY;
            default -> PreviewColumn.Kind.COMPLEX;
        };
        return new PreviewColumn(field.getName(), type.toString(), kind, false, false);
    }

    private static Object value(FieldVector vector, int row) {
        if (vector.isNull(row)) return null;
        if (vector instanceof DateDayVector days) return LocalDate.ofEpochDay(days.get(row));
        Object value = vector.getObject(row);
        if (value instanceof Text text) return text.toString();
        if (value instanceof byte[] bytes) return PreviewValues.binary(bytes.length);
        if (value instanceof List<?> items) return PreviewValues.array(items.size());
        if (value instanceof java.util.Map<?, ?>) return "<struct>";
        return value;
    }

    public String formatLabel() { return "Lance"; }
    public Long snapshotId() { return version; }
    public Long latestSnapshotId() { return latest; }
    public boolean historicalSchema() { return changed; }
    public List<PreviewColumn> columns() { return columns; }
    public List<String> partitionFields() { return List.of(); }
    public List<PartitionSlice> partitions() { return List.of(); }
    public int totalFiles() { return files; }
    public int countFiles(List<PartitionSlice> selection) { return files; }
    public void close() { dataset.close(); }

    @Override
    public PreviewChunk read(ReadSpec spec) {
        var names = Arrays.stream(spec.projection()).mapToObj(i -> columns.get(i).name()).toList();
        var rows = new ArrayList<List<Object>>();
        long read = 0;
        long bytes = 0;
        int scanned = 0;
        int index = spec.splitOffset();
        long offset = spec.skipRows();
        boolean timeout = false;
        try {
            while (index < fragments.size()) {
                var fragment = fragments.get(index);
                int cost = fragment.metadata().getFiles().size();
                if (cost > spec.maxFiles() - scanned) {
                    if (scanned == 0) throw ApiException.badRequest("Too many files in Lance fragment");
                    break;
                }
                long size = fragmentSize(fragment);
                if (size > spec.maxBytes() - bytes) {
                    if (scanned == 0) throw ApiException.badRequest("Lance fragment exceeds preview budget");
                    break;
                }
                scanned += cost;
                bytes += size;
                long length = fragment.metadata().getNumRows();
                if (offset > length) throw ApiException.conflict("Invalid Lance preview offset");
                var options = new ScanOptions.Builder().columns(names).scanInOrder(true)
                        .offset(offset).batchSize(Math.min(256, spec.limit())).batchReadahead(1).build();
                try (var scanner = fragment.newScan(options); var reader = scanner.scanBatches()) {
                    while (rows.size() < spec.limit() && !timeout && reader.loadNextBatch()) {
                        var batch = reader.getVectorSchemaRoot();
                        var vectors = names.stream().map(batch::getVector).toList();
                        for (int row = 0; row < batch.getRowCount(); row++) {
                            List<Object> values = new ArrayList<>(vectors.size());
                            for (var vector : vectors) values.add(value(vector, row));
                            read++;
                            offset++;
                            if (PreviewFilters.testAll(values, spec.filters())) {
                                rows.add(new ArrayList<>(values.subList(0, spec.outputCount())));
                            }
                            timeout = spec.deadlineNanos() > 0 && System.nanoTime() >= spec.deadlineNanos();
                            if (rows.size() == spec.limit() || timeout) break;
                        }
                    }
                }
                if (offset == length) {
                    index++;
                    offset = 0;
                } else if (!timeout && rows.size() < spec.limit()) {
                    throw LancePreviewTableFactory.invalid();
                }
                if (timeout || rows.size() == spec.limit()) break;
            }
            return new PreviewChunk(rows, read, bytes, scanned, index == fragments.size(), index, offset, timeout);
        } catch (ApiException error) {
            throw error;
        } catch (Exception | LinkageError error) {
            throw LancePreviewTableFactory.invalid();
        }
    }
}
