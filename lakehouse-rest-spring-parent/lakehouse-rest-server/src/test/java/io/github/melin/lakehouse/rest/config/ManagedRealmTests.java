// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.github.melin.lakehouse.rest.service.PreviewCursorCodec;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.service.TokenAuthenticationService;
import io.github.melin.lakehouse.rest.service.OidcService;
import io.github.melin.lakehouse.rest.service.AccessTokenService;
import io.github.melin.lakehouse.rest.support.Jwt;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ManagedRealmTests {
    @Test
    void memberDoesNotFallbackToOidcForForeignCallback() {
        var oidc = mock(OidcService.class);
        var access = mock(AccessTokenService.class);
        var auth = new TokenAuthenticationService(new RestServerProperties(), null, access, null, oidc);
        try {
            RequestContext.bindRealm(new RealmContext(UUID.randomUUID(), 2, 2, "TEAM_A"));
            String foreign = Jwt.signHs256(Map.of("iss", "https://other.example", "sub", "same"), new byte[32]);
            assertTrue(auth.authenticateDetailed(foreign).isEmpty());
            verifyNoInteractions(oidc);
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void previewCannotCrossMemberOrResumeWithAnOldRevision() {
        var codec = new PreviewCursorCodec(new RestServerProperties());
        var instance = UUID.randomUUID();
        var cursor = new PreviewCursorCodec.Cursor(null, 0, 0L, "fingerprint", List.of(), "auto", true, 0, null);
        try {
            RequestContext.bindRealm(new RealmContext(instance, 2, 2, "TEAM_A"));
            String signed = codec.encode(cursor);
            assertEquals(cursor, codec.decode(signed));
            RequestContext.bindRealm(new RealmContext(instance, 3, 2, "TEAM_B"));
            assertThrows(ApiException.class, () -> codec.decode(signed));
            RequestContext.bindRealm(new RealmContext(instance, 2, 4, "TEAM_A"));
            assertThrows(ApiException.class, () -> codec.decode(signed));
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void rejectUntrustedRoutesAndNeverReuseLastSuccessfulLookup() throws Exception {
        var settings = new RealmSettings();
        settings.setMode(RealmSettings.Mode.MEMBER);
        settings.setKey("TEAM_A");
        settings.setGatewayHost("a.example.org");
        settings.setGatewaySecret(UUID.randomUUID().toString());
        var active = new RealmContext(UUID.randomUUID(), 2, 2, settings.getKey());
        var directory = mock(RealmDirectory.class);
        when(directory.resolve(true)).thenReturn(active).thenThrow(new DataAccessResourceFailureException("offline"));
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("tasks", mock(RealmTasks.class));
        beans.registerSingleton("realm", active);
        beans.registerSingleton("directory", directory);
        var filter = new RealmFilter(beans.getBeanProvider(RealmContext.class),
                beans.getBeanProvider(RealmDirectory.class), settings, beans.getBeanProvider(RealmTasks.class));
        for (String route : new String[]{"", "TEAM_B", "duplicate", "direct", "missingHost", "conflict",
                "insecure", "twoHosts", "forwarded", "badSecret", "ok", "offline"}) {
            var request = new MockHttpServletRequest("GET", "/v1/paimon/databases");
            if (!route.equals("missingHost")) {
                request.addHeader("X-Forwarded-Host", route.equals("conflict") ? "b.example.org" : "a.example.org");
            }
            if (route.equals("twoHosts")) request.addHeader("X-Forwarded-Host", "a.example.org");
            if (route.equals("forwarded")) request.addHeader("Forwarded", "host=b.example.org");
            if (route.equals("badSecret")) request.addHeader("X-Realm-Gateway", "invalid");
            request.addHeader("X-Forwarded-Proto", route.equals("insecure") ? "http" : "https");
            if (!route.equals("direct")) request.addHeader("X-Realm-Gateway", settings.getGatewaySecret());
            if (!route.isEmpty()) request.addHeader("Polaris-Realm", route.equals("TEAM_B") ? route : "TEAM_A");
            if (route.equals("duplicate")) request.addHeader("Polaris-Realm", "TEAM_A");
            var response = new MockHttpServletResponse();
            filter.doFilter(request, response, (req, res) -> {
                assertEquals("ok", route);
                assertEquals(active, RequestContext.managedRealm().orElseThrow());
            });
            assertEquals(switch (route) {
                case "ok" -> 200;
                case "offline" -> 503;
                default -> 403;
            }, response.getStatus());
            assertTrue(RequestContext.managedRealm().isEmpty());
        }
        verify(directory, times(2)).resolve(true);
    }
}
