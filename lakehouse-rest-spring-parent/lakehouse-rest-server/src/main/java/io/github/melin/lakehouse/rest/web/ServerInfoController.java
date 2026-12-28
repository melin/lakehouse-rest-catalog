// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.config.RealmTasks;
import io.github.melin.lakehouse.rest.config.RealmContext;
import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.service.AuthorizationService;
import io.github.melin.lakehouse.rest.support.ApiException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class ServerInfoController {
    private final RealmTasks realmTasks;
    private final AuthorizationService authorizationService;
    private final io.github.melin.lakehouse.rest.service.OAuthPolicyService policies;

    public record ServerInfo(UUID instanceId, long realmId, String realmKey, long realmRevision,
            String realmMode, String version, boolean roleScope, boolean clientRoleLimit,
            boolean delegationRevocation) {}

    @GetMapping("/api/management/v1/realm-audit")
    public java.util.List<RealmTasks.Trace> timeline(
            @org.springframework.web.bind.annotation.RequestParam(required = false) UUID traceId) {
        if (!RequestContext.authenticated() || !authorizationService.isServiceAdmin(RequestContext.principal())) {
            throw ApiException.forbidden("Realm audit requires an authenticated service administrator");
        }
        return realmTasks.timeline(traceId);
    }

    @GetMapping("/api/management/v1/server-info")
    public ServerInfo serverInfo() {
        if (!RequestContext.authenticated() || !authorizationService.isServiceAdmin(RequestContext.principal())) {
            throw ApiException.forbidden("Server discovery requires an authenticated service administrator");
        }
        RealmContext realm = RequestContext.realm();
        return new ServerInfo(realm.instanceId(), realm.realmId(), realm.realmKey(),
                realm.realmRevision(), realm.managed() ? "MEMBER" : "SINGLE", getClass().getPackage().getImplementationVersion(),
                policies.enabled(), policies.enabled(), policies.enabled());
    }
}
