// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.paimon.service;

import io.github.melin.lakehouse.rest.domain.entity.DatabaseEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.domain.repo.TableRepository;
import io.github.melin.lakehouse.rest.support.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 定位 database 与 table 的公共入口。
 *
 * <p>拆成独立组件是为了避免 {@code TableService} 与 {@code PartitionService}
 * 之间出现循环依赖：两者都只依赖这里，不互相依赖。
 */
@Service
@RequiredArgsConstructor
public class TableLookup {

    private final DatabaseService databaseService;
    private final TableRepository tableRepository;

    /** 按路径解析 database，不存在时抛出 404 DATABASE。 */
    @Transactional(readOnly = true)
    public DatabaseEntity requireDatabase(String prefix, String databaseName) {
        return databaseService.require(prefix, databaseName);
    }

    /** 在调用方事务中先锁定表，再读取 schema 和基础快照，避免两个写入者同时通过版本检查。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public TableEntity requireForUpdate(String prefix, String databaseName, String tableName) {
        DatabaseEntity database = databaseService.require(prefix, databaseName);
        return tableRepository.findLockedByCatalogIdAndDatabaseIdAndName(
                        database.getCatalogId(), database.getId(), tableName)
                .orElseThrow(() -> ApiException.tableNotExist(tableName));
    }

    /** 按路径解析表，不存在时抛出 404 TABLE。 */
    @Transactional(readOnly = true)
    public TableEntity requireTable(String prefix, String databaseName, String tableName) {
        DatabaseEntity database = databaseService.require(prefix, databaseName);
        return tableRepository
                .findByCatalogIdAndDatabaseIdAndName(database.getCatalogId(), database.getId(), tableName)
                .orElseThrow(() -> ApiException.tableNotExist(tableName));
    }
}
