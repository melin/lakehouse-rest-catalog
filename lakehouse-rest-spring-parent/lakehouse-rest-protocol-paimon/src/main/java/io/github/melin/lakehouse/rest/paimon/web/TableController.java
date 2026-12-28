// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.paimon.web;

import io.github.melin.lakehouse.rest.paimon.dto.IndexDtos;
import io.github.melin.lakehouse.rest.paimon.dto.TableDtos;
import io.github.melin.lakehouse.rest.paimon.service.CredentialService;
import io.github.melin.lakehouse.rest.paimon.service.TableIndexService;
import io.github.melin.lakehouse.rest.paimon.service.TableService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * 表端点：列举、创建、注册、变更、删除，以及提交、回滚、快照与数据访问授权。
 *
 * <p><b>{@code POST /v1/{prefix}/tables/rename} 不在这里。</b>那条路径与 Iceberg 规格
 * 逐字相同、请求体不同，两个面各写一个映射会让 Spring 以 {@code Ambiguous mapping}
 * 启动失败，因此它上移到了 core 的 {@code CatalogRenameController}，
 * 在那里按 catalog 格式分派回本面的 {@code PaimonProtocol}。
 */
@RestController
@RequestMapping("/v1/{prefix}")
@RequiredArgsConstructor
public class TableController {

    private final TableService tableService;
    private final CredentialService credentialService;
    private final TableIndexService tableIndexService;

    // ------------------------------------------------------------------ 列举

    @GetMapping("/databases/{database}/tables")
    public TableDtos.ListTablesResponse listTables(@PathVariable String prefix,
                                                   @PathVariable String database,
                                                   @RequestParam(required = false) Integer maxResults,
                                                   @RequestParam(required = false) String pageToken,
                                                   @RequestParam(required = false) String tableNamePattern,
        @RequestParam(name = "page", required = false) Integer page,
        @RequestParam(name = "pageSize", required = false) Integer pageSize) {
        return tableService.list(prefix, database, maxResults, pageToken, tableNamePattern, page, pageSize);
    }

    @GetMapping("/databases/{database}/table-details")
    public TableDtos.ListTableDetailsResponse listTableDetails(@PathVariable String prefix,
                                                               @PathVariable String database,
                                                               @RequestParam(required = false) Integer maxResults,
                                                               @RequestParam(required = false) String pageToken,
                                                               @RequestParam(required = false) String tableNamePattern,
                                                               @RequestParam(required = false) String tableType,
        @RequestParam(name = "page", required = false) Integer page,
        @RequestParam(name = "pageSize", required = false) Integer pageSize) {
        return tableService.listDetails(prefix, database, maxResults, pageToken, tableNamePattern, tableType, page, pageSize);
    }

    @GetMapping("/tables")
    public TableDtos.ListTablesGloballyResponse listTablesGlobally(@PathVariable String prefix,
                                                                   @RequestParam(required = false) String databaseNamePattern,
                                                                   @RequestParam(required = false) String tableNamePattern,
                                                                   @RequestParam(required = false) Integer maxResults,
                                                                   @RequestParam(required = false) String pageToken) {
        return tableService.listGlobally(prefix, databaseNamePattern, tableNamePattern, maxResults, pageToken);
    }

    // ------------------------------------------------------------------ 单表

    @PostMapping("/databases/{database}/tables")
    public ResponseEntity<Void> createTable(@PathVariable String prefix,
                                            @PathVariable String database,
                                            @RequestBody(required = false) TableDtos.CreateTableRequest request) {
        tableService.create(prefix, database, request);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/databases/{database}/register")
    public ResponseEntity<Void> registerTable(@PathVariable String prefix,
                                              @PathVariable String database,
                                              @RequestBody(required = false) TableDtos.RegisterTableRequest request) {
        tableService.register(prefix, database, request);
        return ResponseEntity.ok().build();
    }

    @GetMapping("/tables/id/{tableId}")
    public TableDtos.GetTableResponse getTableById(@PathVariable String prefix, @PathVariable String tableId) {
        return tableService.getById(prefix, tableId);
    }

    @GetMapping("/databases/{database}/tables/{table}")
    public TableDtos.GetTableResponse getTable(@PathVariable String prefix,
                                               @PathVariable String database,
                                               @PathVariable String table) {
        return tableService.get(prefix, database, table);
    }

    @PostMapping("/databases/{database}/tables/{table}")
    public ResponseEntity<Void> alterTable(@PathVariable String prefix,
                                           @PathVariable String database,
                                           @PathVariable String table,
                                           @RequestBody(required = false) TableDtos.AlterTableRequest request) {
        tableService.alter(prefix, database, table, request);
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/databases/{database}/tables/{table}")
    public ResponseEntity<Void> dropTable(@PathVariable String prefix,
                                          @PathVariable String database,
                                          @PathVariable String table) {
        tableService.drop(prefix, database, table);
        return ResponseEntity.ok().build();
    }

    // ------------------------------------------------------------------ 提交与回滚

    /**
     * 提交快照。
     *
     * <p>收到的请求体按原始 JSON 树接手、而不是直接绑成 {@code CommitTableRequest}：
     * 服务端除了落库，还要把 {@code snapshot} 那段原文写进仓库，绑成 DTO 会丢掉规格没建模过的字段
     * （客户端送的是完整的 Paimon {@code Snapshot}）。报文形状不变，只是这一层不再替服务端
     * 丢掉它看不见的字段。
     */
    @PostMapping("/databases/{database}/tables/{table}/commit")
    public TableDtos.CommitTableResponse commitTable(@PathVariable String prefix,
                                                     @PathVariable String database,
                                                     @PathVariable String table,
                                                     @RequestBody(required = false) JsonNode body) {
        return tableService.commit(prefix, database, table, body);
    }

    @PostMapping("/databases/{database}/tables/{table}/rollback")
    public ResponseEntity<Void> rollbackTable(@PathVariable String prefix,
                                              @PathVariable String database,
                                              @PathVariable String table,
                                              @RequestBody(required = false) TableDtos.RollbackTableRequest request) {
        tableService.rollback(prefix, database, table, request);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/databases/{database}/tables/{table}/rollback-schema")
    public ResponseEntity<Void> rollbackSchema(@PathVariable String prefix,
                                               @PathVariable String database,
                                               @PathVariable String table,
                                               @RequestBody(required = false) TableDtos.RollbackSchemaRequest request) {
        tableService.rollbackSchema(prefix, database, table, request);
        return ResponseEntity.ok().build();
    }

    // ------------------------------------------------------------------ 快照

    @GetMapping("/databases/{database}/tables/{table}/snapshot")
    public TableDtos.GetTableSnapshotResponse getTableSnapshot(@PathVariable String prefix,
                                                               @PathVariable String database,
                                                               @PathVariable String table) {
        return tableService.getTableSnapshot(prefix, database, table);
    }

    @GetMapping("/databases/{database}/tables/{table}/snapshots")
    public TableDtos.ListSnapshotsResponse listSnapshots(@PathVariable String prefix,
                                                         @PathVariable String database,
                                                         @PathVariable String table,
                                                         @RequestParam(required = false) Integer maxResults,
                                                         @RequestParam(required = false) String pageToken,
        @RequestParam(name = "page", required = false) Integer page,
        @RequestParam(name = "pageSize", required = false) Integer pageSize) {
        return tableService.listSnapshots(prefix, database, table, maxResults, pageToken, page, pageSize);
    }

    @GetMapping("/databases/{database}/tables/{table}/snapshots/{version}")
    public TableDtos.GetVersionSnapshotResponse getVersionSnapshot(@PathVariable String prefix,
                                                                   @PathVariable String database,
                                                                   @PathVariable String table,
                                                                   @PathVariable String version) {
        return tableService.getVersionSnapshot(prefix, database, table, version);
    }

    // ------------------------------------------------------------------ 数据访问

    @GetMapping("/databases/{database}/tables/{table}/token")
    public TableDtos.GetTableDataTokenResponse getTableToken(@PathVariable String prefix,
                                                             @PathVariable String database,
                                                             @PathVariable String table) {
        return credentialService.token(prefix, database, table);
    }

    @PostMapping("/databases/{database}/tables/{table}/auth")
    public TableDtos.AuthTableQueryResponse authTableQuery(@PathVariable String prefix,
                                                           @PathVariable String database,
                                                           @PathVariable String table,
                                                           @RequestBody(required = false) TableDtos.AuthTableQueryRequest request) {
        return credentialService.auth(prefix, database, table, request);
    }

    // ------------------------------------------------------------------ 索引元数据

    /**
     * 读取表的索引元数据（全局索引 / 删除向量等）。
     *
     * <p>数据来自 Paimon 的 {@code $table_indexes} 系统表，由服务端用 Paimon Java SDK 直接读取，
     * 不依赖 Spark。表尚未建立任何索引时返回空列表而非 404。本端点不在 Paimon 官方 REST
     * 规格内，已在 {@code scripts/verify-console.py} 的扩展端点白名单里登记。
     */
    @GetMapping("/databases/{database}/tables/{table}/indexes")
    public IndexDtos.ListTableIndexesResponse listIndexes(@PathVariable String prefix,
                                                          @PathVariable String database,
                                                          @PathVariable String table) {
        return tableIndexService.listIndexes(prefix, database, table);
    }
}
