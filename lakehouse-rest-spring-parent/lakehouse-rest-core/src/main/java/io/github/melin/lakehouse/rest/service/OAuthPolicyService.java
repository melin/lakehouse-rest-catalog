package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.config.RealmContext;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.domain.entity.OAuthBindingEntity;
import io.github.melin.lakehouse.rest.domain.entity.PrincipalEntity;
import io.github.melin.lakehouse.rest.domain.repo.OAuthBindingRepository;
import io.github.melin.lakehouse.rest.domain.repo.PrincipalRepository;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Digests;
import io.github.melin.lakehouse.rest.support.Json;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** One client authenticates exactly one local service principal. Policy follows the principal across key rotation. */
@Service
@RequiredArgsConstructor
@Transactional
public class OAuthPolicyService {
    private final OAuthBindingRepository bindings;
    private final PrincipalRepository principals;
    private final RestServerProperties properties;
    private final Clock clock;
    private final RoleSnapshot snapshots;
    private final RealmContext realm;

    public record ClientRoles(String clientId, String principalId, java.util.Map<String, String> rolesById) {}

    public ClientRoles clientRoles(String clientId) {
        var principal = owner(clientId, false);
        var roles = new java.util.TreeMap<String, String>();
        snapshots.assigned(principal.getId()).forEach(role -> roles.put(role.id(), role.name()));
        return new ClientRoles(clientId, principal.getId(), roles);
    }

    public record PolicyInput(String principalId, Set<String> roleIds, long maxTtlSeconds,
            boolean allowExchange, boolean requireDelegation, boolean enabled, long expectedRevision) {
        public PolicyInput {
            roleIds = canonical(roleIds);
        }
    }
    public record Policy(String clientId, PolicyInput limits, long policyRevision, String grantsDigest) {}
    public record DelegationInput(String clientId, String principalId, Set<String> roleIds,
            long expiresAt, long policyRevision) {
        public DelegationInput {
            roleIds = canonical(roleIds);
        }
    }

    private static Set<String> canonical(Set<String> ids) {
        if (ids == null || ids.size() > 32 || ids.stream().anyMatch(id -> id == null || id.isBlank() || id.length() > 64)) {
            throw new IllegalArgumentException("Invalid role IDs");
        }
        return java.util.Collections.unmodifiableSet(new java.util.TreeSet<>(ids));
    }
    public record Delegation(String id, DelegationInput limits, boolean revoked) {}
    private record Receipt(String digest, String result) {}

    public boolean enabled() {
        return properties.getAuth().isRoleScopeEnabled() && properties.getAuth().isEnabled()
                && properties.getAuthorization().isEnabled();
    }

    private String key(String kind, String id) {
        return Digests.sha256Hex(Json.write(List.of(realm.realmId(), kind, id)));
    }

    private <T> T read(String key, Class<T> type) {
        return bindings.findById(key).map(row -> Json.read(row.getPayload(), type)).orElse(null);
    }

    private void write(String key, Object value) {
        var entity = bindings.findById(key).orElseGet(OAuthBindingEntity::new);
        entity.setKey(key);
        entity.setPayload(Json.write(value));
        bindings.save(entity);
    }

    @Transactional(readOnly = true, propagation = Propagation.SUPPORTS)
    String policyKey(String principalId) {
        return key("policy", principalId);
    }

    Policy policyFor(String principalId) {
        return read(policyKey(principalId), Policy.class);
    }

    public Policy getPolicy(String clientId) {
        return required(policyFor(owner(clientId, false).getId()));
    }

    public Delegation getDelegation(String id) {
        return required(lookup(id));
    }

    Delegation lookup(String id) {
        return read(key("delegation", id), Delegation.class);
    }

    private static <T> T required(T value) {
        if (value == null) {
            throw new ApiException(404, null, null, "Authorization not found");
        }
        return value;
    }

    private PrincipalEntity owner(String clientId, boolean lock) {
        requireId(clientId);
        var owner = required(principals.findByClientId(clientId).orElse(null));
        if (lock) {
            owner = required(principals.lockByName(owner.getName()).orElse(null));
        }
        if (!clientId.equals(owner.getClientId())) {
            throw ApiException.conflict("Client changed");
        }
        return owner;
    }

    public Policy putPolicy(String clientId, PolicyInput input, String requestId) {
        var owner = owner(clientId, true);
        return once("policy", clientId, requestId, input, Policy.class, () -> {
            if (!owner.getId().equals(input.principalId()) || input.maxTtlSeconds() < 1
                    || input.maxTtlSeconds() > 86400) {
                throw ApiException.badRequest("Invalid principal, role set or TTL");
            }
            var current = policyFor(owner.getId());
            long revision = current == null ? 0 : current.policyRevision();
            checkRevision(input.expectedRevision(), revision);
            String digest = input.enabled() ? snapshots.approve(owner.getId(), input.roleIds()) : "";
            var policy = new Policy(clientId, input, revision + 1, digest);
            write(policyKey(owner.getId()), policy);
            return policy;
        });
    }

    public Delegation create(String id, DelegationInput input, String requestId) {
        requireId(id);
        var owner = owner(input.clientId(), true);
        return once("create", id, requestId, input, Delegation.class, () -> {
            if (lookup(id) != null) {
                throw ApiException.conflict("Delegation ID already used");
            }
            var policy = required(policyFor(owner.getId()));
            checkRevision(input.policyRevision(), policy.policyRevision());
            long remaining = input.expiresAt() - clock.instant().getEpochSecond();
            if (!policy.limits().enabled() || !policy.clientId().equals(input.clientId())
                    || !owner.getId().equals(input.principalId())
                    || input.roleIds().isEmpty() || !policy.limits().roleIds().containsAll(input.roleIds())
                    || remaining <= 0 || remaining > policy.limits().maxTtlSeconds()) {
                throw ApiException.badRequest("Delegation exceeds client policy");
            }
            var result = new Delegation(id, input, false);
            write(key("delegation", id), result);
            return result;
        });
    }

    public Delegation revoke(String id, String requestId) {
        var current = getDelegation(id);
        return once("revoke", id, requestId, id, Delegation.class, () -> {
            var terminal = new Delegation(id, current.limits(), true);
            write(key("delegation", id), terminal);
            return terminal;
        });
    }

    private static void requireId(String id) {
        if (id == null || id.isBlank() || id.length() > 255) {
            throw ApiException.badRequest("Missing or invalid identifier");
        }
    }

    private static void checkRevision(long expected, long actual) {
        if (expected != actual) {
            throw new ApiException(412, null, null, "Stale policy revision");
        }
    }

    private <T> T once(String action, String object, String requestId, Object input, Class<T> type,
            java.util.function.Supplier<T> operation) {
        requireId(requestId);
        String receiptKey = key(action + "-receipt", Json.write(List.of(RequestContext.principal(), object, requestId)));
        String digest = Digests.sha256Hex(Json.write(input));
        var receipt = read(receiptKey, Receipt.class);
        if (receipt != null) {
            if (!Objects.equals(digest, receipt.digest())) {
                throw ApiException.conflict("Idempotency key reused with different input");
            }
            // A delayed retry must never claim that a revoked delegation is still active.
            if (type == Delegation.class) {
                return type.cast(getDelegation(object));
            }
            return Json.read(receipt.result(), type);
        }
        T result = operation.get();
        write(receiptKey, new Receipt(digest, Json.write(result)));
        return result;
    }
}
