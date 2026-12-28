// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.service.AuthorizationService;
import io.github.melin.lakehouse.rest.service.OAuthPolicyService;
import io.github.melin.lakehouse.rest.service.OAuthPolicyService.Delegation;
import io.github.melin.lakehouse.rest.service.OAuthPolicyService.DelegationInput;
import io.github.melin.lakehouse.rest.service.OAuthPolicyService.Policy;
import io.github.melin.lakehouse.rest.service.OAuthPolicyService.PolicyInput;
import io.github.melin.lakehouse.rest.support.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/management/v1")
public class OAuthPolicyController {
    private final OAuthPolicyService policies;
    private final AuthorizationService authorization;

    private void requireAdmin() {
        if (!policies.enabled() || !RequestContext.authenticated()
                || !authorization.isServiceAdmin(RequestContext.principal())) {
            throw ApiException.forbidden("OAuth management requires an authenticated service administrator");
        }
    }

    @GetMapping("/oauth-clients/{id}/roles")
    public OAuthPolicyService.ClientRoles roles(@PathVariable String id) {
        requireAdmin();
        return policies.clientRoles(id);
    }

    @GetMapping("/oauth-clients/{id}/policy")
    public Policy policy(@PathVariable String id) {
        requireAdmin();
        return policies.getPolicy(id);
    }

    @PutMapping("/oauth-clients/{id}/policy")
    public Policy update(@PathVariable String id, @RequestHeader("Idempotency-Key") String key,
                         @RequestBody PolicyInput input) {
        requireAdmin();
        return policies.putPolicy(id, input, key);
    }

    @GetMapping("/delegations/{id}")
    public Delegation delegation(@PathVariable String id) {
        requireAdmin();
        return policies.getDelegation(id);
    }

    @PutMapping("/delegations/{id}")
    public Delegation create(@PathVariable String id, @RequestHeader("Idempotency-Key") String key,
                             @RequestBody DelegationInput input) {
        requireAdmin();
        return policies.create(id, input, key);
    }

    @DeleteMapping("/delegations/{id}")
    public Delegation revoke(@PathVariable String id, @RequestHeader("Idempotency-Key") String key) {
        requireAdmin();
        return policies.revoke(id, key);
    }

    @ExceptionHandler({OptimisticLockingFailureException.class, DataIntegrityViolationException.class})
    @ResponseStatus(org.springframework.http.HttpStatus.CONFLICT)
    public void concurrentChange() {}
}
