package io.github.melin.lakehouse.rest.paimon.service;

import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.dto.PermissionDtos;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.service.AuthorizationService;
import io.github.melin.lakehouse.rest.service.DataPolicyService;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.ResourceType;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 仅在定位表和判权期间占用业务连接。缓存等待、外部签发和返回前复查在此事务结束后进行。 */
@Service
@RequiredArgsConstructor
public class PaimonTicketAccess {
    private final TableLookup tableLookup;
    private final CatalogRepository catalogRepository;
    private final AuthorizationService authorization;
    private final DataPolicyService dataPolicyService;

    record Grant(CatalogRepository.CredentialTarget target, boolean allowWrite) {}

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public Grant check(String prefix, String database, String table) {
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
        return new Grant(target, allowWrite);
    }
}
