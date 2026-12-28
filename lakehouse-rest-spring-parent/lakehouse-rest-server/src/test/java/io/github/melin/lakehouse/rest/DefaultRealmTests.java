// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import io.github.melin.lakehouse.rest.config.RequestContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "lakehouse.rest.auth.enabled=true",
        "lakehouse.rest.auth.tokens[0]=realm-admin",
        "lakehouse.rest.auth.tokens[1]=realm-user",
        "lakehouse.rest.auth.access-token.signing-key=dGVzdC1zaWduaW5nLWtleS0zMi1ieXRlcy1sb25nISE=",
        "lakehouse.rest.auth.token-principals.realm-admin=root",
        "lakehouse.rest.auth.token-principals.realm-user=user",
        "lakehouse.rest.authorization.service-admins[0]=root"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class DefaultRealmTests {
    private static final String INFO = "/api/management/v1/server-info";
    @Autowired MockMvc mvc;

    @Test
    void singleRealmDoesNotServeOperatorConsole() throws Exception {
        assertEquals(404, mvc.perform(get("/console/realm/index.html")).andReturn().getResponse().getStatus());
        assertEquals(404, mvc.perform(get("/console/realm/assets/test.js")).andReturn().getResponse().getStatus());
    }

    @Test
    void singleRealmIsExplicitAndDoesNotImplyScopedTokens() throws Exception {
        assertEquals(401, mvc.perform(get(INFO)).andReturn().getResponse().getStatus());
        assertEquals(403, mvc.perform(get(INFO).header("Authorization", "Bearer realm-user"))
                .andReturn().getResponse().getStatus());
        var legacy = mvc.perform(get(INFO).header("Authorization", "Bearer realm-admin"))
                .andReturn().getResponse();
        assertEquals(200, legacy.getStatus(), legacy.getContentAsString());
        String body = legacy.getContentAsString();
        assertTrue(body.contains("\"realmMode\":\"SINGLE\""));
        assertTrue(body.contains("\"roleScope\":false"));
        assertTrue(body.contains("\"realmKey\":\"DEFAULT\""));
        assertEquals(body, mvc.perform(get(INFO).header("Authorization", "Bearer realm-admin")
                .header("Polaris-Realm", "DEFAULT")).andReturn().getResponse().getContentAsString());
        assertThrows(IllegalStateException.class, RequestContext::realm);
    }

    @Test
    void rejectWrongRealmBeforeAuthenticationIncludingExemptPaths() throws Exception {
        for (String path : new String[]{INFO, "/v1/config", "/v1/a/namespaces", "/lance/v1/namespace",
                "/api/catalog/v1/oauth/tokens", "/v1/oauth/tokens", "/api/console/v1/login"}) {
            assertEquals(400, mvc.perform(get(path).header("X-Realm-Gateway", "misrouted"))
                    .andReturn().getResponse().getStatus(), path);
            for (String value : new String[]{"", "other", "DEFAULT,other"}) {
                assertEquals(400, mvc.perform(post(path).header("Polaris-Realm", value))
                        .andReturn().getResponse().getStatus(), path);
            }
            assertEquals(400, mvc.perform(get(path).header("Polaris-Realm", "DEFAULT", "DEFAULT"))
                    .andReturn().getResponse().getStatus(), path);
            assertThrows(IllegalStateException.class, RequestContext::realm);
        }
    }
}
