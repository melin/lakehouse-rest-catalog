// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.support;

import java.util.List;
import java.util.stream.Collectors;

/** Only server-resolved role names are used for RBAC. IDs and the grant snapshot prevent name reuse. */
public record RoleScope(String principalId, String clientId, List<Role> roles, long policyRevision,
        String delegationId, long deadline, String instanceId, long realmId, long realmRevision) {
    public record Role(String id, String name, String assignmentId, String grants) {}

    public RoleScope {
        roles = List.copyOf(roles);
        if (roles.isEmpty()) {
            throw new IllegalArgumentException("Empty role scope");
        }
    }

    public String value() {
        return roles.stream().map(r -> "PRINCIPAL_ROLE:" + r.name()).collect(Collectors.joining(" "));
    }
}
