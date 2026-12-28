package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.PrincipalEntity;
import io.github.melin.lakehouse.rest.domain.entity.PrincipalRoleAssignmentEntity;
import io.github.melin.lakehouse.rest.domain.entity.PrincipalRoleEntity;
import io.github.melin.lakehouse.rest.domain.entity.PrincipalSource;
import io.github.melin.lakehouse.rest.domain.repo.PrincipalRepository;
import io.github.melin.lakehouse.rest.domain.repo.PrincipalRoleAssignmentRepository;
import io.github.melin.lakehouse.rest.domain.repo.PrincipalRoleRepository;
import io.github.melin.lakehouse.rest.dto.ManagementDtos.CreatePrincipalRequest;
import io.github.melin.lakehouse.rest.dto.ManagementDtos.GrantPrincipalRoleRequest;
import io.github.melin.lakehouse.rest.dto.ManagementDtos.Principal;
import io.github.melin.lakehouse.rest.dto.ManagementDtos.PrincipalRole;
import io.github.melin.lakehouse.rest.dto.ManagementDtos.PrincipalRoles;
import io.github.melin.lakehouse.rest.dto.ManagementDtos.PrincipalWithCredentials;
import io.github.melin.lakehouse.rest.dto.ManagementDtos.Principals;
import io.github.melin.lakehouse.rest.dto.ManagementDtos.ResetPrincipalRequest;
import io.github.melin.lakehouse.rest.dto.ManagementDtos.UpdatePrincipalRequest;
import io.github.melin.lakehouse.rest.event.CatalogEvent;
import io.github.melin.lakehouse.rest.event.CatalogEventPublisher;
import io.github.melin.lakehouse.rest.event.CatalogEventType;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Paging;
import io.github.melin.lakehouse.rest.support.ResourceType;
import io.github.melin.lakehouse.rest.support.Secrets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 管理主体（principal）的增删改查与凭据管理。
 *
 * <p>对应管理规格的 {@code /principals} 一族端点。凭据语义：
 * 创建、{@code rotate}、{@code reset} 三个操作会返回明文 {@code clientSecret}，
 * 其余任何响应都不含密钥，库中只存摘要。
 *
 * <p><b>主体是 realm 级资源，不属于任何 catalog</b>：事件里的 {@code catalog} 列
 * 留空串，控制台在「全部 Catalog」下能看见、按目录筛时看不见——这正是它的语义。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PrincipalService {

    private final PrincipalRepository principalRepository;
    private final PrincipalRoleRepository principalRoleRepository;
    private final PrincipalRoleAssignmentRepository principalRoleAssignmentRepository;
    private final CatalogEventPublisher events;

    /**
     * {@code GET /principals?page=&pageSize=}：远程分页。
     *
     * <p>排序键是名称（仓储的派生查询已经按它升序），因此同一页两次请求结果一致。
     * 不传分页参数时给全量、{@code page} 为 {@code null}——脚本与 Spark 客户端不受影响。
     */
    @Transactional(readOnly = true)
    public Principals list(Integer page, Integer pageSize) {
        return list(null, page, pageSize);
    }

    /**
     * {@code GET /principals?source=&page=&pageSize=}：按来源过滤的远程分页。
     *
     * <p>控制台要能把「IdP 来的」与「本地建的」分开看：前者没有凭据、
     * 不能在这里改密码，后者不会因为登录自动出现。过滤在内存里做，
     * 因为主体表本来就一次性全取——加一个派生查询只是把同样的工作挪进数据库。
     *
     * @param source {@code LOCAL} / {@code OIDC}；空表示不过滤。
     *               取值不认识时按「不过滤」处理，而不是 400：
     *               这是控制台的一个下拉框，写错不该让整页打不开
     */
    @Transactional(readOnly = true)
    public Principals list(String source, Integer page, Integer pageSize) {
        PrincipalSource filter = parseSource(source);
        List<Principal> result = new ArrayList<>();
        for (PrincipalEntity entity : filter == null
                ? principalRepository.findAllByOrderByNameAsc()
                : principalRepository.findBySourceOrderByNameAsc(filter)) {
            result.add(toDto(entity));
        }
        Paging.Paged<Principal> paged = Paging.paged(result, page, pageSize);
        return paged == null ? new Principals(result, null) : new Principals(paged.items(), paged.meta());
    }

    /** {@code POST /principals}。返回的凭据是本主体密钥的唯一一次明文出现。 */
    @Transactional
    public PrincipalWithCredentials create(CreatePrincipalRequest request) {
        String name = request == null || request.principal() == null
                ? null : request.principal().name();
        if (name == null || name.isBlank()) {
            throw ApiException.badRequest("principal.name is required");
        }
        if (principalRepository.existsByName(name)) {
            throw ApiException.managementAlreadyExist(ResourceType.PRINCIPAL, name);
        }

        Map<String, String> properties = request.principal().properties();

        PrincipalEntity entity = new PrincipalEntity();
        entity.setId(Paging.newId());
        entity.setName(name);
        String email = request.principal() == null ? null : blankToNull(request.principal().email());
        entity.setEmail(email);
        entity.setProperties(properties == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(properties));
        entity.setCredentialRotationRequired(Boolean.TRUE.equals(request.credentialRotationRequired()));
        entity.markCreated(RequestContext.principal(), RequestContext.now());

        String clientId = Secrets.newClientId();
        String secret = Secrets.newSecret();
        applyCredential(entity, clientId, secret);

        PrincipalEntity saved = principalRepository.save(entity);
        events.publish(CatalogEventType.PRINCIPAL_CREATED, "", CatalogEvent.TARGET_PRINCIPAL, name,
                Map.of("rotationRequired", saved.isCredentialRotationRequired()));
        return withCredentials(saved, secret);
    }

    /** {@code GET /principals/{principalName}}。 */
    @Transactional(readOnly = true)
    public Principal get(String name) {
        return toDto(require(name));
    }

    /** {@code PUT /principals/{principalName}}。 */
    @Transactional
    public Principal update(String name, UpdatePrincipalRequest request) {
        PrincipalEntity entity = principalRepository.lockByName(name)
                .orElseThrow(() -> ApiException.managementNotExist(ResourceType.PRINCIPAL, name));
        if (request == null || request.currentEntityVersion() == null) {
            throw ApiException.badRequest("currentEntityVersion is required");
        }
        if (request.currentEntityVersion() != entity.getEntityVersion()) {
            throw ApiException.entityVersionMismatch(ResourceType.PRINCIPAL, name,
                    request.currentEntityVersion(), entity.getEntityVersion());
        }
        if (request.properties() == null && request.disabled() == null) {
            throw ApiException.badRequest("properties or disabled is required");
        }
        if (request.disabled() != null) {
            if (request.disabled() && entity.getName().equalsIgnoreCase(RequestContext.principal())) {
                throw ApiException.badRequest("Cannot disable the current principal");
            }
            entity.setDisabled(request.disabled());
        }
        if (request.properties() != null) {
            entity.setProperties(new LinkedHashMap<>(request.properties()));
        }
        entity.setEntityVersion(entity.getEntityVersion() + 1);
        entity.touch(RequestContext.principal(), RequestContext.now());
        PrincipalEntity saved = principalRepository.save(entity);
        events.publish(CatalogEventType.PRINCIPAL_UPDATED, "", CatalogEvent.TARGET_PRINCIPAL, name,
                Map.of("entityVersion", saved.getEntityVersion(), "disabled", saved.isDisabled()));
        return toDto(saved);
    }

    /**
     * {@code DELETE /principals/{principalName}}。
     *
     * <p>级联清理该主体持有的全部 principal role 分配。规格没有 cascade 参数，
     * 这里按级联实现，理由是残留的角色分配会让主体名无法被重新创建。
     */
    @Transactional
    public void delete(String name) {
        PrincipalEntity entity = require(name);
        principalRoleAssignmentRepository.deleteByPrincipalId(entity.getId());
        principalRepository.delete(entity);
        events.publish(CatalogEventType.PRINCIPAL_DROPPED, "", CatalogEvent.TARGET_PRINCIPAL, name,
                Map.of());
    }

    private static void requireUnscopedCredentialChange() {
        if (RequestContext.roleScope() != null) {
            throw ApiException.forbidden("Role scoped tokens cannot change principal credentials");
        }
    }

    /** {@code POST /principals/{principalName}/rotate}：换密钥，保留 clientId。 */
    @Transactional
    public PrincipalWithCredentials rotate(String name) {
        requireUnscopedCredentialChange();
        PrincipalEntity entity = require(name);
        String secret = Secrets.newSecret();
        String clientId = entity.getClientId() == null ? Secrets.newClientId() : entity.getClientId();
        applyCredential(entity, clientId, secret);
        entity.setCredentialRotationRequired(false);
        entity.setEntityVersion(entity.getEntityVersion() + 1);
        entity.touch(RequestContext.principal(), RequestContext.now());
        // 属性里不放 clientId / secret：轮换这件事本身要留痕，但审计表不该成为
        // 第二份凭据来源
        events.publish(CatalogEventType.PRINCIPAL_CREDENTIALS_ROTATED, "",
                CatalogEvent.TARGET_PRINCIPAL, name, Map.of());
        return withCredentials(principalRepository.save(entity), secret);
    }

    /**
     * {@code POST /principals/{principalName}/reset}。
     *
     * <p>规格的 {@code ResetPrincipalRequest} 两个字段都是可选的：都给了就按给定值重置，
     * 只给 {@code clientId} 就沿用该 id 重新生成密钥，都不给则全部重新生成。
     */
    @Transactional
    public PrincipalWithCredentials reset(String name, ResetPrincipalRequest request) {
        requireUnscopedCredentialChange();
        PrincipalEntity entity = require(name);
        String clientId = request == null || request.clientId() == null || request.clientId().isBlank()
                ? Secrets.newClientId()
                : request.clientId();
        String secret = request == null || request.clientSecret() == null || request.clientSecret().isBlank()
                ? Secrets.newSecret()
                : request.clientSecret();

        applyCredential(entity, clientId, secret);
        entity.setCredentialRotationRequired(false);
        entity.setEntityVersion(entity.getEntityVersion() + 1);
        entity.touch(RequestContext.principal(), RequestContext.now());
        events.publish(CatalogEventType.PRINCIPAL_CREDENTIALS_RESET, "",
                CatalogEvent.TARGET_PRINCIPAL, name, Map.of());
        return withCredentials(principalRepository.save(entity), secret);
    }

    /**
     * {@code GET /principals/{principalName}/principal-roles?page=&pageSize=}。
     *
     * <p>一个主体挂的角色通常个位数，但表格一视同仁地走远程分页：页大小与翻页语义
     * 只有一套，页面不需要为「这个小列表」另存一套本地切片逻辑。
     * 顺序按角色名——{@code findAllById} 不保证顺序，分页会因此漂移。
     */
    @Transactional(readOnly = true)
    public PrincipalRoles listRoles(String principalName, Integer page, Integer pageSize) {
        PrincipalEntity entity = require(principalName);
        List<String> roleIds = principalRoleAssignmentRepository.findByPrincipalId(entity.getId())
                .stream().map(PrincipalRoleAssignmentEntity::getPrincipalRoleId).toList();
        List<PrincipalRole> roles = new ArrayList<>();
        for (PrincipalRoleEntity role : principalRoleRepository.findAllById(roleIds)) {
            roles.add(ManagementMappers.toDto(role));
        }
        roles.sort(Comparator.comparing(PrincipalRole::name));
        Paging.Paged<PrincipalRole> paged = Paging.paged(roles, page, pageSize);
        return paged == null ? new PrincipalRoles(roles, null) : new PrincipalRoles(paged.items(), paged.meta());
    }

    /**
     * {@code PUT /principals/{principalName}/principal-roles}：把 principal role 授予主体。
     *
     * <p>路径里只有主体名，被授予的角色名来自请求体
     * {@code GrantPrincipalRoleRequest.principalRole.name}。
     *
     * <p>幂等：重复授予同一角色不报错，便于重复执行同一段脚本。
     */
    @Transactional
    public void grantRole(String principalName, GrantPrincipalRoleRequest request) {
        String principalRoleName = request == null || request.principalRole() == null
                ? null : request.principalRole().name();
        if (principalRoleName == null || principalRoleName.isBlank()) {
            throw ApiException.badRequest("principalRole.name is required");
        }
        PrincipalEntity principal = require(principalName);
        PrincipalRoleEntity role = requireRole(principalRoleName);
        if (principalRoleAssignmentRepository.existsByPrincipalIdAndPrincipalRoleId(
                principal.getId(), role.getId())) {
            return;
        }
        PrincipalRoleAssignmentEntity assignment = new PrincipalRoleAssignmentEntity();
        assignment.setId(Paging.newId());
        assignment.setPrincipalId(principal.getId());
        assignment.setPrincipalRoleId(role.getId());
        assignment.markCreated(RequestContext.principal(), RequestContext.now());
        principalRoleAssignmentRepository.save(assignment);
        events.publish(CatalogEventType.PRINCIPAL_ROLE_ASSIGNED, "",
                CatalogEvent.TARGET_PRINCIPAL, principalName, Map.of("role", principalRoleName));
    }

    /** {@code DELETE /principals/{principalName}/principal-roles/{principalRoleName}}。 */
    @Transactional
    public void revokeRole(String principalName, String principalRoleName) {
        PrincipalEntity principal = require(principalName);
        PrincipalRoleEntity role = requireRole(principalRoleName);
        boolean assigned = principalRoleAssignmentRepository.findByPrincipalId(principal.getId())
                .stream().anyMatch(a -> a.getPrincipalRoleId().equals(role.getId()));
        if (!assigned) {
            throw ApiException.assignmentNotExist(ResourceType.PRINCIPAL_ROLE, principalRoleName,
                    "Principal role " + principalRoleName + " is not assigned to principal " + principalName);
        }
        principalRoleAssignmentRepository
                .deleteByPrincipalIdAndPrincipalRoleId(principal.getId(), role.getId());
        events.publish(CatalogEventType.PRINCIPAL_ROLE_REVOKED, "",
                CatalogEvent.TARGET_PRINCIPAL, principalName, Map.of("role", principalRoleName));
    }

    /** 按名称取主体，不存在则 404。 */
    @Transactional(readOnly = true)
    public PrincipalEntity require(String name) {
        if (name == null || name.isBlank()) {
            throw ApiException.badRequest("principal name is required");
        }
        return principalRepository.findByName(name)
                .orElseThrow(() -> ApiException.managementNotExist(ResourceType.PRINCIPAL, name));
    }

    /** 主体名 → 其持有的全部 principal role 名，供授权判定使用。 */
    @Transactional(readOnly = true)
    public List<String> roleNamesOf(String principalName) {
        return principalRepository.findByName(principalName)
                .map(principal -> principalRoleAssignmentRepository.findByPrincipalId(principal.getId())
                        .stream()
                        .map(assignment -> principalRoleRepository.findById(assignment.getPrincipalRoleId())
                                .map(PrincipalRoleEntity::getName).orElse(null))
                        .filter(Objects::nonNull)
                        .toList())
                .orElse(List.of());
    }

    /** 实体 → 管理规格的 {@code Principal}。不含任何密钥信息。 */
    public Principal toDto(PrincipalEntity entity) {
        return ManagementMappers.toDto(entity);
    }

    private PrincipalRoleEntity requireRole(String name) {
        if (name == null || name.isBlank()) {
            throw ApiException.badRequest("principal role name is required");
        }
        return principalRoleRepository.findByName(name)
                .orElseThrow(() -> ApiException.managementNotExist(ResourceType.PRINCIPAL_ROLE, name));
    }

    /** 来源过滤值 → 枚举。空或认不出都是「不过滤」。 */
    private static PrincipalSource parseSource(String source) {
        if (source == null || source.isBlank()) {
            return null;
        }
        try {
            return PrincipalSource.valueOf(source.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void applyCredential(PrincipalEntity entity, String clientId, String secret) {
        String salt = Secrets.newSalt();
        entity.setClientId(clientId);
        entity.setSecretSalt(salt);
        entity.setSecretHash(Secrets.hash(salt, secret));
    }

    private PrincipalWithCredentials withCredentials(PrincipalEntity entity, String secret) {
        Map<String, Object> credentials = new LinkedHashMap<>();
        credentials.put("clientId", entity.getClientId());
        credentials.put("clientSecret", secret);
        return new PrincipalWithCredentials(toDto(entity), credentials);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
