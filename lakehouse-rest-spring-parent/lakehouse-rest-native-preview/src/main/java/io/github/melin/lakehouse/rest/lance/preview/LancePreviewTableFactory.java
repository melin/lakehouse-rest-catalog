// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.lance.preview;

import io.github.melin.lakehouse.rest.lance.service.LanceCatalogSupport;
import io.github.melin.lakehouse.rest.preview.PreviewTable;
import io.github.melin.lakehouse.rest.preview.PreviewTableFactory;
import io.github.melin.lakehouse.rest.preview.PreviewTarget;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.CatalogFormat;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.lance.Dataset;
import org.lance.ReadOptions;
import org.springframework.stereotype.Component;

/** 原生 Lance 只打开允许位置内的本地数据集，不让 SDK 自行发现云端身份。 */
@Component
public final class LancePreviewTableFactory implements PreviewTableFactory {
    private final LanceCatalogSupport support;

    public LancePreviewTableFactory(LanceCatalogSupport support) {
        this.support = support;
    }

    @Override
    public CatalogFormat format() {
        return CatalogFormat.LANCE;
    }

    @Override
    public PreviewTable open(PreviewTarget target, Long snapshotId) {
        var catalog = target.catalog();
        String location = target.table().getPath();
        try {
            Path root = local(location).toRealPath();
            List<String> allowed = catalog.getAllowedLocations();
            if (allowed == null || allowed.isEmpty()) {
                allowed = List.of(catalog.getWarehouse());
            }
            boolean accepted = false;
            for (String entry : allowed) {
                if (entry.startsWith("/") || entry.startsWith("file:")) {
                    Path base = local(entry);
                    if (Files.exists(base) && root.startsWith(base.toRealPath())) {
                        accepted = true;
                        break;
                    }
                }
            }
            if (!accepted) throw ApiException.badRequest("Lance dataset outside allowed locations");
            for (String child : List.of("_versions", "data", "_deletions", "_indices")) {
                if (Files.isSymbolicLink(root.resolve(child))) throw invalid();
            }
            var latest = support.latestVersion(catalog, location);
            if (latest == null) throw invalid();
            var selected = snapshotId == null || snapshotId == latest.version() ? latest
                    : support.probeVersion(catalog, location, snapshotId);
            if (selected == null) throw ApiException.snapshotNotExist(snapshotId);
            for (var file : List.of(latest, selected)) {
                if (Files.isSymbolicLink(local(file.path()))) throw invalid();
            }
            var current = support.manifest(catalog, latest);
            var manifest = selected == latest ? current : support.manifest(catalog, selected);
            if (manifest.version() != selected.version() || current.version() != latest.version()) throw invalid();
            Dataset dataset = Dataset.open().uri(root.toString())
                    .readOptions(new ReadOptions.Builder().setVersion(selected.version()).build()).build();
            try {
                if (dataset.version() != selected.version()) throw invalid();
                return new LancePreviewTable(dataset, root, selected.version(), latest.version(),
                        !manifest.fields().equals(current.fields()));
            } catch (Exception | LinkageError error) {
                dataset.close();
                throw error;
            }
        } catch (ApiException error) {
            throw error;
        } catch (Exception | LinkageError error) {
            // 原生异常可能包含路径、数据内容或对象存储配置。
            throw invalid();
        }
    }

    private static Path local(String value) {
        if (value != null && value.startsWith("/")) return Path.of(value);
        if (value != null && value.startsWith("file:")) return Path.of(URI.create(value));
        throw ApiException.badRequest("Lance preview requires a local FILE dataset");
    }

    static ApiException invalid() {
        return ApiException.badRequest("Cannot read the selected Lance dataset or manifest");
    }
}
