package io.github.melin.lakehouse.rest.paimon.service;

import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.dto.PermissionDtos;
import io.github.melin.lakehouse.rest.dto.StorageDtos.StorageConfigInfo;
import io.github.melin.lakehouse.rest.service.AuthorizationService;
import io.github.melin.lakehouse.rest.service.DataPolicyService;
import io.github.melin.lakehouse.rest.service.StorageCredentialCache;
import io.github.melin.lakehouse.rest.service.StorageRuntimePolicy;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.CatalogFormat;
import io.github.melin.lakehouse.rest.support.ResourceType;
import io.github.melin.lakehouse.rest.support.StorageConfigs;
import java.util.List;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 缓存命中时复用判权连接复查版本。未命中时在事务外等待或签发，再独立复查。 */
@Service
@RequiredArgsConstructor
public class PaimonTicketAccess {
    private final TableLookup tableLookup;
    private final CatalogRepository catalogRepository;
    private final AuthorizationService authorization;
    private final DataPolicyService dataPolicyService;
    private final StorageRuntimePolicy storagePolicy;
    private final StorageCredentialCache cache;

    record Grant(CatalogRepository.CredentialTarget target, Supplier<StorageCredentialCache.Cached> ticket) {}

    /** 返回仅供本次请求立即执行的取票动作。调用方在事务代理返回之后执行。 */
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public Grant prepare(String prefix, String database, String table) {
        var target = catalogRepository.findPaimonCredentialTarget(prefix, database, table)
                .orElseGet(() -> {
                    // 保留缺失资源、格式不匹配与旧格式目录的原始解析和错误语义。
                    var found = tableLookup.requireTable(prefix, database, table);
                    var owner = catalogRepository.findById(found.getCatalogId())
                            .orElseThrow(() -> ApiException.managementNotExist(ResourceType.CATALOG, prefix));
                    return new CatalogRepository.CredentialTarget(owner, found.getId(), found.getPath());
                });
        dataPolicyService.requireRawCredentialsAllowed(prefix, database, table);
        // 票里要不要写权限，判据是这个调用者**对这张表**有没有 UPDATE——
        // 不是建 catalog 时谁选了什么（设计稿 §2.3）。协议形状不变：字段一个没多，
        // policy 变宽变窄。写票与只读票在缓存里也是两个键，否则先到的那一次
        // 决定了后来者拿到哪一种。
        boolean allowWrite = authorization.allows(prefix, PermissionDtos.ResourceType.TABLE,
                List.of(database), table, Access.UPDATE);
        var catalog = target.catalog();
        storagePolicy.requireCacheAccess(catalog);
        StorageConfigInfo storage = StorageConfigs.of(catalog);
        String issue = StorageConfigs.tableCredentialIssue(storage, target.path(), CatalogFormat.PAIMON);
        if (issue != null) {
            throw ApiException.notImplemented(issue);
        }

        String key = StorageCredentialCache.key(StorageCredentialCache.scope(catalog), storage,
                target.path(), allowWrite);
        var hit = cache.ready(key);
        if (hit.isPresent()) {
            // READ_COMMITTED 下重新读取代次，不能只凭最初定位表时读到的版本放行。
            storagePolicy.requireCurrent(catalog);
            return new Grant(target, hit::get);
        }
        return new Grant(target, () -> resolveMiss(target, storage, allowWrite, key));
    }

    private StorageCredentialCache.Cached resolveMiss(CatalogRepository.CredentialTarget target,
                                                       StorageConfigInfo storage, boolean allowWrite, String key) {
        var catalog = target.catalog();
        // singleflight：一批引擎同时启动时，同一张表只会打一次 AssumeRole
        StorageCredentialCache.Cached cached = cache.resolve(key, () -> {
            // 只有实际签发者会把配置用于外部调用，必须在调用前确认版本仍有效。
            storagePolicy.requireCurrent(catalog);
            return storagePolicy.credentialManager().vend(storage, target.tableId(), target.path(), allowWrite);
        });
        // 二次查询命中和等待其他线程签发的请求也必须独立复查，拒绝跨实例作废前的票。
        storagePolicy.requireCurrent(catalog);
        return cached;
    }
}
