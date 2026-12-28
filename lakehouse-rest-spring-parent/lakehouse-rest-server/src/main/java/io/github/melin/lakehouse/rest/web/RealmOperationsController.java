// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.config.MemberDatabase;
import io.github.melin.lakehouse.rest.config.RealmDirectory;
import io.github.melin.lakehouse.rest.config.RealmDirectory.Entry;
import io.github.melin.lakehouse.rest.config.RealmDirectory.State;
import io.github.melin.lakehouse.rest.support.ApiException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/operations/v1/realms")
@ConditionalOnProperty(name = "lakehouse.realm.mode", havingValue = "CONTROL")
@RequiredArgsConstructor
public class RealmOperationsController {
    private final RealmDirectory directory;
    private final MemberDatabase databases;

    @PostMapping
    public MemberDatabase.Result prepare(@RequestBody MemberDatabase.Request request) {
        return databases.execute(request);
    }

    public record Registration(UUID storeId, String gatewayHost) {}
    public record Transition(State state, long expectedRevision) {}

    @GetMapping
    public RealmDirectory.Page list(@RequestParam(defaultValue = "0") long after,
                                    @RequestParam(defaultValue = "25") int limit,
                                    @RequestParam(defaultValue = "") String query,
                                    @RequestParam(required = false) State state) {
        return directory.list(after, limit, query, state);
    }

    @GetMapping("/{key}")
    public Entry get(@PathVariable String key) {
        return directory.get(key);
    }

    @PutMapping("/{key}")
    public Entry register(@PathVariable String key, @RequestHeader("Idempotency-Key") String request,
                          @RequestBody Registration registration) {
        return directory.apply(key, request, registration.storeId(), registration.gatewayHost(), State.PROVISIONING, 0);
    }

    @PatchMapping("/{key}")
    public Entry transition(@PathVariable String key, @RequestHeader("Idempotency-Key") String request,
                            @RequestBody Transition transition) {
        if (transition.state() == State.PROVISIONING) {
            throw ApiException.badRequest("Registration requires PUT");
        }
        return directory.apply(key, request, null, null, transition.state(), transition.expectedRevision());
    }
}
