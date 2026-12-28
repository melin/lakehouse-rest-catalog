// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.config;

import static org.junit.jupiter.api.Assertions.*;

import io.github.melin.lakehouse.rest.support.ApiException;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MemberDatabaseTests {
    private final RealmSettings settings = new RealmSettings();
    private final MemberDatabase service = new MemberDatabase(settings);

    private MemberDatabase.Request target(String engine, String host, int port) {
        return new MemberDatabase.Request("TEST", engine, host, port, "team", "app",
                "private-password", null, null, null, null);
    }

    @Test
    void targetsAreClosedByDefaultAndDoNotAcceptJdbcOptions() {
        var target = target("postgresql", "db.example.org", 5432);
        assertFalse(target.toString().contains("private-password"));
        assertEquals(422, assertThrows(ApiException.class, () -> service.url(target)).getStatus());
        settings.setMemberTargets(Set.of("postgresql://db.example.org:5432/team"));
        assertThrows(ApiException.class, () -> service.url(target("postgresql", "db.example.org", 5433)));
        for (String host : Set.of("db.example.org:5432", "user@host", "a,b", "a/b", "a?sslmode=disable", "a#")) {
            assertEquals(400, assertThrows(ApiException.class, () -> service.url(target("mysql", host, 3306))).getStatus());
        }
    }

    @Test
    void remoteConnectionsVerifyServerIdentity() {
        settings.setMemberTargets(Set.of("postgresql://db.example.org:5432/team", "mysql://db.example.org:3306/team"));
        assertTrue(service.url(target("postgresql", "db.example.org", 5432)).contains("sslmode=verify-full"));
        assertTrue(service.url(target("mysql", "db.example.org", 3306)).contains("sslMode=VERIFY_IDENTITY"));
    }
}
