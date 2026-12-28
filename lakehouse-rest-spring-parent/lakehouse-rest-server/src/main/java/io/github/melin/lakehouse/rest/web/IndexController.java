// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.OptimizationJobEntity;
import io.github.melin.lakehouse.rest.dto.OptimizationDtos;
import io.github.melin.lakehouse.rest.dto.OptimizationDtos.IndexActionRequest;
import io.github.melin.lakehouse.rest.dto.OptimizationDtos.Job;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.service.AuthorizationService;
import io.github.melin.lakehouse.rest.service.OptimizationJobService;
import io.github.melin.lakehouse.rest.service.TableOptimizationService;
import io.github.melin.lakehouse.rest.support.OptimizationOptions.Action;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 表索引的按需管理端点（{@code /api/management/v1/indexes}）。
 *
 * <p>「索引」Tab 上的建/删是<b>按需提交的一次性任务</b>，不复用存储优化策略（没有开关、没有默认值、
 * 不参与调度）：用户点一次就提交一次，参数随任务明细落库、直接透传给执行侧
 * （{@code CALL sys.create/drop_global_index}）。因此这里不复用 {@link OptimizationController} 的策略
 * 端点，而是独立一条小路由，保持「索引 = 按需动作」的语义不被策略循环污染。
 *
 * <p>权限沿用 catalog 级属性权限：建/删索引是写操作，用 {@code CATALOG_WRITE_PROPERTIES}；
 * 授权关闭时这些检查全部放行，与其余管理端点一致。读索引元数据仍走 Paimon 协议面的
 * {@code /databases/{database}/tables/{table}/indexes}（查 {@code $table_indexes} 系统表）。
 *
 * <p>返回 {@code 201 Created}：建/删索引是「提交一个异步任务」，成功只意味着批次已落库、
 * 不代表索引已经生效——与前端的「立即优化」握手方式一致。
 */
@RestController
@RequestMapping("/api/management/v1/indexes")
@RequiredArgsConstructor
public class IndexController {

    private final TableOptimizationService optimizationService;
    private final OptimizationJobService jobService;
    private final AuthorizationService authorizationService;

    /** {@code POST /indexes/tables/{catalog}/{database}/{table}/build}：提交一次建索引任务。 */
    @PostMapping("/tables/{catalogName}/{databaseName}/{tableName}/build")
    public ResponseEntity<Job> build(@PathVariable String catalogName, @PathVariable String databaseName,
                                     @PathVariable String tableName,
                                     @RequestBody(required = false) IndexActionRequest request) {
        requireCatalog(catalogName, Access.ALTER, "build a table index");
        OptimizationJobEntity created = optimizationService.runIndex(catalogName, databaseName, tableName,
                Action.INDEX_BUILD, optionsOf(request), RequestContext.principal());
        return ResponseEntity.status(HttpStatus.CREATED).body(jobService.detail(created.getId(), revealToken()));
    }

    /** {@code POST /indexes/tables/{catalog}/{database}/{table}/drop}：提交一次删索引任务。 */
    @PostMapping("/tables/{catalogName}/{databaseName}/{tableName}/drop")
    public ResponseEntity<Job> drop(@PathVariable String catalogName, @PathVariable String databaseName,
                                    @PathVariable String tableName,
                                    @RequestBody(required = false) IndexActionRequest request) {
        requireCatalog(catalogName, Access.ALTER, "drop a table index");
        OptimizationJobEntity created = optimizationService.runIndex(catalogName, databaseName, tableName,
                Action.INDEX_DROP, optionsOf(request), RequestContext.principal());
        return ResponseEntity.status(HttpStatus.CREATED).body(jobService.detail(created.getId(), revealToken()));
    }

    // ------------------------------------------------------------------ 内部

    private static java.util.Map<String, String> optionsOf(IndexActionRequest request) {
        return request == null || request.options() == null ? null : request.options();
    }

    /**
     * 批次详情里要不要带上回调令牌。
     *
     * <p>授权关闭时服务端的数据面本来就是全开的，此时对匿名调用方隐藏一个「只对本批次有效」的
     * 令牌没有意义，反而挡住本地调试与端到端测试。授权开启时只对服务管理员可见。
     */
    private boolean revealToken() {
        return !authorizationService.enabled()
                || authorizationService.isServiceAdmin(RequestContext.principal());
    }

    private void requireCatalog(String catalogName, Access access, String action) {
        authorizationService.requireCatalog(catalogName, access, action);
    }
}
