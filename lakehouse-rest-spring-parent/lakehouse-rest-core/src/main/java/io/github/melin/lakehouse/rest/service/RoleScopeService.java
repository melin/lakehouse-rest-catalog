package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RealmContext;
import io.github.melin.lakehouse.rest.domain.entity.PrincipalEntity;
import io.github.melin.lakehouse.rest.domain.repo.PrincipalRepository;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.AuthenticatedToken;
import io.github.melin.lakehouse.rest.support.RoleScope;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RoleScopeService {
    private static final String PREFIX = "PRINCIPAL_ROLE:";
    private final RealmContext realm;
    private final OAuthPolicyService policies;
    private final RoleSnapshot snapshots;
    private final PrincipalRepository principals;
    private final AccessTokenService tokens;

    static ApiException invalidScope() {
        return ApiException.protocolError(400, "invalid_scope",
                "Expected assigned PRINCIPAL_ROLE names or PRINCIPAL_ROLE:ALL for an unrestricted client");
    }

    private static ApiException invalidGrant() {
        return ApiException.protocolError(400, "invalid_grant", "Authorization unavailable or expired");
    }

    private static Set<String> parse(String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        var names = new HashSet<String>();
        for (String item : value.trim().split(" +")) {
            if (!item.startsWith(PREFIX) || item.length() == PREFIX.length()
                    || item.chars().anyMatch(Character::isWhitespace)) {
                throw invalidScope();
            }
            names.add(item.substring(PREFIX.length()));
        }
        if (names.size() > 32 || names.contains("ALL") && names.size() != 1) {
            throw invalidScope();
        }
        return names.contains("ALL") ? Set.of() : names;
    }

    public RoleScope issue(PrincipalEntity owner, String scope, String delegationId) {
        var requested = parse(scope);
        var policy = policies.policyFor(owner.getId());
        if (requested.isEmpty()) {
            if (policy != null || delegationId != null) {
                throw invalidScope();
            }
            return null;
        }
        if (!policies.enabled()) {
            throw invalidScope();
        }
        long deadline = Long.MAX_VALUE;
        long revision = 0;
        List<RoleScope.Role> allowed;
        if (policy != null) {
            var limits = policy.limits();
            if (!limits.enabled() || !policy.clientId().equals(owner.getClientId())
                    || !owner.getId().equals(limits.principalId())) {
                throw invalidGrant();
            }
            revision = policy.policyRevision();
            deadline = tokens.nowSeconds() + limits.maxTtlSeconds();
            allowed = snapshots.resolve(owner.getId(), limits.roleIds(), Set.of());
            if (!RoleSnapshot.digest(allowed).equals(policy.grantsDigest())) {
                throw invalidGrant();
            }
            if (limits.requireDelegation() || delegationId != null) {
                if (delegationId == null) {
                    throw invalidGrant();
                }
                var grant = policies.lookup(delegationId);
                if (grant == null || grant.revoked() || grant.limits().expiresAt() <= tokens.nowSeconds()
                        || grant.limits().policyRevision() != revision
                        || !owner.getId().equals(grant.limits().principalId())
                        || !owner.getClientId().equals(grant.limits().clientId())) {
                    throw invalidGrant();
                }
                deadline = Math.min(deadline, grant.limits().expiresAt());
                allowed = allowed.stream().filter(r -> grant.limits().roleIds().contains(r.id())).toList();
            }
        } else {
            if (delegationId != null) {
                throw invalidGrant();
            }
            allowed = snapshots.resolve(owner.getId(), Set.of(), requested);
        }
        RealmContext current = io.github.melin.lakehouse.rest.config.RequestContext.boundRealm().orElse(realm);
        return new RoleScope(owner.getId(), owner.getClientId(), select(allowed, requested), revision,
                delegationId, deadline, current.instanceId().toString(), current.realmId(), current.realmRevision());
    }

    private static List<RoleScope.Role> select(List<RoleScope.Role> upper, Set<String> names) {
        var result = upper.stream().filter(r -> names.contains(r.name())).toList();
        if (names.isEmpty() || result.size() != names.size()) {
            throw invalidScope();
        }
        return result;
    }

    public RoleScope exchange(AuthenticatedToken subject, String requested) {
        var old = subject.scope();
        if (old == null) {
            var names = parse(requested);
            if (names.isEmpty()) {
                return null;
            }
            var owner = principals.findByName(subject.principal()).orElseThrow(RoleScopeService::invalidScope);
            if (policies.policyFor(owner.getId()) != null) {
                throw invalidGrant();
            }
            return issue(owner, requested, null);
        }
        if (old.policyRevision() != 0) {
            var policy = policies.policyFor(old.principalId());
            if (policy == null || !policy.limits().allowExchange() || policy.policyRevision() != old.policyRevision()) {
                throw invalidGrant();
            }
        }
        if (requested == null) {
            return old;
        }
        return new RoleScope(old.principalId(), old.clientId(), select(old.roles(), parse(requested)),
                old.policyRevision(), old.delegationId(), old.deadline(), old.instanceId(), old.realmId(), old.realmRevision());
    }

    // 每条放行路径都在单条语句内检查主体和策略，不必为每次认证切换连接隔离级别。
    @Transactional(readOnly = true, propagation = Propagation.SUPPORTS)
    public boolean validUnscoped(String principal) {
        return principals.findTokenStateByName(principal)
                .map(state -> !state.disabled() && (!state.hasBindings()
                        || principals.activeWithoutPolicy(principal, state.id(), policies.policyKey(state.id()))))
                .orElse(true);
    }

    /** Re-read authoritative policy, membership and grants on each local token use, including renewals. */
    public boolean valid(AuthenticatedToken token) {
        var scope = token.scope();
        if (scope == null) {
            return principals.findByName(token.principal()).map(p -> policies.policyFor(p.getId()) == null).orElse(true);
        }
        var owner = principals.findById(scope.principalId()).orElse(null);
        if (owner == null || owner.isDisabled() || !owner.getName().equals(token.principal())
                || scope.deadline() <= tokens.nowSeconds()) {
            return false;
        }
        try {
            var current = issue(owner, scope.value(), scope.delegationId());
            return current != null && current.roles().equals(scope.roles())
                    && java.util.Objects.equals(current.clientId(), scope.clientId())
                    && current.instanceId().equals(scope.instanceId()) && current.realmId() == scope.realmId()
                    && current.realmRevision() == scope.realmRevision() && scope.deadline() <= current.deadline()
                    && current.policyRevision() == scope.policyRevision();
        } catch (ApiException denied) {
            return false;
        }
    }
}
