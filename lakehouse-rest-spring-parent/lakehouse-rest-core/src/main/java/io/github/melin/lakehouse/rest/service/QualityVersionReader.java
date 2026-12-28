// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;

/** 外部写入可能不经过目录，调度时由对应协议读取存储上的最新版本。 */
public interface QualityVersionReader {
    String format();
    Long latestVersion(CatalogEntity catalog, TableEntity table);
}
