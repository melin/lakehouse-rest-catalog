// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.domain.entity.PermissionAssignmentEntity;
import io.github.melin.lakehouse.rest.domain.entity.PrincipalRoleAssignmentEntity;
import io.github.melin.lakehouse.rest.domain.repo.PermissionAssignmentRepository;
import io.github.melin.lakehouse.rest.domain.repo.PrincipalRoleAssignmentRepository;
import io.github.melin.lakehouse.rest.domain.repo.PrincipalRoleRepository;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Digests;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.RoleScope.Role;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class RoleSnapshot {
    private final PrincipalRoleRepository roles;
    private final PrincipalRoleAssignmentRepository memberships;
    private final PermissionAssignmentRepository permissions;

    List<Role> assigned(String principalId) {
        var ids = memberships.findByPrincipalId(principalId).stream()
                .map(PrincipalRoleAssignmentEntity::getPrincipalRoleId).collect(Collectors.toSet());
        return resolve(principalId, ids, Set.of());
    }

    String approve(String principalId, Set<String> ids) {
        var selected = resolve(principalId, ids, Set.of());
        if (selected.size() != ids.size()) {
            throw ApiException.badRequest("Role not assigned to client principal");
        }
        return digest(selected);
    }

    static String digest(List<Role> roles) {
        return Digests.sha256Hex(Json.write(roles));
    }

    // Read all three sets in batches. A removed and recreated assignment has a new ID.
    List<Role> resolve(String principalId, Set<String> ids, Set<String> names) {
        if (ids.isEmpty() && names.isEmpty()) {
            return List.of();
        }
        var assigned = memberships.findByPrincipalId(principalId).stream().collect(Collectors.toMap(
                PrincipalRoleAssignmentEntity::getPrincipalRoleId, PrincipalRoleAssignmentEntity::getId));
        var candidates = ids.isEmpty() ? roles.findByNameIn(names) : roles.findAllByIdIn(ids);
        var selected = candidates.stream().filter(role -> assigned.containsKey(role.getId()))
                .filter(role -> ids.contains(role.getId()) || names.contains(role.getName())).toList();
        if (selected.isEmpty()) {
            return List.of();
        }
        var grants = permissions.findByPrincipalIn(selected.stream().map(r -> "role:" + r.getName()).toList())
                .stream().collect(Collectors.groupingBy(PermissionAssignmentEntity::getPrincipal));
        return selected.stream().map(role -> {
            var entries = grants.getOrDefault("role:" + role.getName(), List.of()).stream()
                    .map(p -> Json.write(java.util.Arrays.asList(p.getId(), p.getCatalogId(), p.getResourceType(),
                            p.getLocatorHash(), p.getAccess(), p.getExpireTime(), p.getColumnsJson())))
                    .sorted().toList();
            return new Role(role.getId(), role.getName(), assigned.get(role.getId()),
                    Digests.sha256Hex(Json.write(entries)));
        }).sorted(Comparator.comparing(Role::name)).toList();
    }
}
