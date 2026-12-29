package io.github.melin.lakehouse.rest.paimon.service;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.dto.PermissionDtos;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.dto.StorageDtos.StorageConfigInfo;
import io.github.melin.lakehouse.rest.dto.TypeDtos;
import io.github.melin.lakehouse.rest.paimon.dto.TableDtos;
import io.github.melin.lakehouse.rest.paimon.support.Codecs;
import io.github.melin.lakehouse.rest.service.AuthorizationService;
import io.github.melin.lakehouse.rest.service.DataPolicyService;
import io.github.melin.lakehouse.rest.service.StorageCredentialCache;
import io.github.melin.lakehouse.rest.service.StorageCredentialManager;
import io.github.melin.lakehouse.rest.service.StorageRuntimePolicy;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.ResourceType;
import io.github.melin.lakehouse.rest.support.CatalogFormat;
import io.github.melin.lakehouse.rest.support.StorageConfigs;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 表级数据访问授权，对应 Polaris 的凭证下发模型。
 *
 * <p>引擎不直接持有对象存储的长期密钥：先向目录服务申请一份范围限定到单表、
 * 有明确过期时间的凭据，服务端确认调用方有权访问该表后才签发。
 *
 * <p><b>下发什么由 catalog 的存储类型决定。</b>本类只负责定位 catalog、
 * 走缓存、把结果的过期时刻算出来；具体产出哪些键、密钥从哪一级配置取，
 * 都交给 {@link StorageRuntimePolicy} 选定的 {@link StorageCredentialManager}。
 * 这样各存储类型（S3 / Azure / GCS / OBS / OSS / FILE）的键名与取值规则集中在一个类里，
 * 不会因为类型变多而把本类写成一张大分支表。
 *
 * <p><b>过期时刻来自缓存。</b>同一份凭据在有效期内被反复请求时，返回的是同一个
 * 过期时刻，而不是「当前时间 + TTL」。差异在这里很实际：后者会让调用方以为
 * 每次拿到的都是一份全新的、完整时长的凭据，而实际上密钥没变。
 *
 * <p><b>票的写权限跟着调用者走，不由建 catalog 的人决定。</b>同一个 {@code /token}，
 * 对该表有 {@code UPDATE} 的人拿到的是可写票（policy 覆盖读写），只有 {@code SELECT}
 * 的人拿到只读票。这条判据放在这里而不是放在表单上：建 catalog 的人通常不知道
 * 谁会来写（设计稿 §2），而「能不能写这张表」与「有没有 {@code UPDATE}」是同一个问题。
 *
 * <p><b>鉴权分两步。</b>「能调这个端点」是拦截器按 {@code CatalogAccessRules} 判的
 * {@code USE_CREDENTIAL}；「票里能不能含库里存的那对长期密钥」在这里再判一次
 * {@code USE_SECRET}。第二步必须留在这里：它取决于**签发结果**而不是路径，
 * 同一个端点可能发短期票、也可能发库里的 AK/SK。
 */
@Service
@RequiredArgsConstructor
public class CredentialService {

    private final TableLookup tableLookup;
    private final CatalogRepository catalogRepository;
    private final StorageRuntimePolicy storagePolicy;
    private final StorageCredentialCache cache;
    private final AuthorizationService authorization;
    private final DataPolicyService dataPolicyService;

    /** {@code GET .../tables/{table}/token}：签发数据访问凭据。 */
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public TableDtos.GetTableDataTokenResponse token(String prefix, String database, String table) {
        var target = catalogRepository.findPaimonCredentialTarget(prefix, database, table)
                .orElseGet(() -> {
                    // 保留缺失资源、格式不匹配与旧格式目录的原始解析和错误语义。
                    var found = tableLookup.requireTable(prefix, database, table);
                    var owner = catalogRepository.findById(found.getCatalogId())
                            .orElseThrow(() -> ApiException.managementNotExist(ResourceType.CATALOG, prefix));
                    return new CatalogRepository.CredentialTarget(owner, found.getId(), found.getPath());
                });
        dataPolicyService.requireRawCredentialsAllowed(prefix, database, table);
        CatalogEntity catalog = target.catalog();
        storagePolicy.requireCacheAccess(catalog);
        StorageConfigInfo storage = StorageConfigs.of(catalog);
        String issue = StorageConfigs.tableCredentialIssue(storage, target.path(), CatalogFormat.PAIMON);
        if (issue != null) {
            throw ApiException.notImplemented(issue);
        }

        // 票里要不要写权限，判据是这个调用者**对这张表**有没有 UPDATE——
        // 不是建 catalog 时谁选了什么（设计稿 §2.3）。协议形状不变：字段一个没多，
        // policy 变宽变窄。写票与只读票在缓存里也是两个键，否则先到的那一次
        // 决定了后来者拿到哪一种。
        boolean allowWrite = authorization.allows(prefix, PermissionDtos.ResourceType.TABLE,
                List.of(database), table, Access.UPDATE);
        String key = StorageCredentialCache.key(StorageCredentialCache.scope(catalog), storage,
                target.path(), allowWrite);
        // singleflight：一批引擎同时启动时，同一张表只会打一次 AssumeRole
        StorageCredentialCache.Cached cached = cache.resolve(key, () -> {
            // 只有实际签发者会把配置用于外部调用，必须在调用前确认版本仍有效。
            storagePolicy.requireCurrent(catalog);
            return storagePolicy.credentialManager().vend(storage, target.tableId(), target.path(), allowWrite);
        });
        // 命中缓存和等待其他线程签发的请求也必须独立复查，拒绝跨实例作废前的票。
        storagePolicy.requireCurrent(catalog);

        // 端点本身要求 USE_CREDENTIAL（能取票）；票里若有**没有时限的那对长期密钥**，
        // 还要 USE_SECRET（能拿走存着的钥匙）。判据在凭据自己身上，所以只能在这之后判：
        // 路径上区分不出来——同一个 /token，relay 发的是库里的 AK/SK，s3-token 发的是
        // 现签的短期票，用配置反推就会造出「配了 STS 但其实没签」这类错位（设计稿 §5.8）。
        if (cached.credential().hasSecrets() && !cached.credential().shortLived()) {
            dataPolicyService.requireUnscopedCredentialsAllowed(prefix);
        }
        if (cached.credential().carriesLongTermKeyPair()) {
            // 本文件里的 ResourceType 是 support 包那个（ApiException 的定位符），
            // 权限判定要的是 PermissionDtos 里那个同名的枚举——两者不是一回事，写全限定名
            authorization.require(prefix, PermissionDtos.ResourceType.TABLE, List.of(database), table,
                    Access.USE_SECRET, "receive the long-term access key stored in catalog " + prefix
                            + " (grant USE_SECRET on this table, or switch the catalog to a"
                            + " short-lived credential provider)");
        }

        // 同一个时刻回两个名字：规格写的是 expiresAt，Paimon 客户端读的是 expiresAtMillis。
        // 理由与后果见 GetTableDataTokenResponse 的注释。
        long expiresAt = cached.expiresAtMillis();
        var token = new LinkedHashMap<>(cached.credential().token());
        if (token.containsKey("lakehouse.session.expires-at-ms")) {
            // Paimon 按 token 内容在进程内缓存 FileIO。续票上下文必须按调用者、委派和表隔离，
            // 不能写回多个调用者共享的云凭据缓存。
            token.put("lakehouse.session.prefix", prefix);
            token.put("lakehouse.session.database", database);
            token.put("lakehouse.session.table", table);
            token.put("lakehouse.session.id", String.valueOf(target.tableId()));
            token.put("lakehouse.session.root", target.path());
            token.put("lakehouse.session.principal", RequestContext.principal());
            var scope = RequestContext.roleScope();
            if (scope != null) token.put("lakehouse.session.delegation", scope.delegationId());
        }
        return new TableDtos.GetTableDataTokenResponse(token, expiresAt, expiresAt);
    }

    /**
     * {@code POST .../tables/{table}/auth}：查询鉴权。
     *
     * <p>返回该查询需要附加的行过滤表达式与列脱敏规则；请求的列若不在表 schema 中，
     * 直接以 403 拒绝。当前实现不配置策略，因此返回空的过滤与脱敏规则。
     */
    @Transactional(readOnly = true)
    public TableDtos.AuthTableQueryResponse auth(String prefix, String database, String table,
                                                 TableDtos.AuthTableQueryRequest request) {
        TableEntity target = tableLookup.requireTable(prefix, database, table);
        if (request != null && request.select() != null && !request.select().isEmpty()) {
            Set<String> known = new HashSet<>(columnNames(Codecs.readSchema(target.getSchemaDoc())));
            for (String column : request.select()) {
                if (column != null && !column.isBlank() && !known.contains(column)) {
                    throw ApiException.forbidden("Table has no permission for column: " + column);
                }
            }
        }
        return new TableDtos.AuthTableQueryResponse(new ArrayList<>(), new LinkedHashMap<>());
    }

    private static List<String> columnNames(TypeDtos.Schema schema) {
        List<String> names = new ArrayList<>();
        for (TypeDtos.DataField field : schema.getFields()) {
            if (field != null && field.getName() != null) {
                names.add(field.getName());
            }
        }
        return names;
    }
}
