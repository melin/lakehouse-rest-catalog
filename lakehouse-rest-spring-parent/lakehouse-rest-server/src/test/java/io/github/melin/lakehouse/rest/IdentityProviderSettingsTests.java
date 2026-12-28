// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:oidc-write;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "lakehouse.rest.authorization.enabled=true",
        "lakehouse.rest.auth.enabled=true",
        "lakehouse.rest.auth.tokens[0]=root",
        "lakehouse.rest.auth.tokens[1]=reader",
        "lakehouse.rest.auth.console.oidc.enabled=true",
        "lakehouse.rest.auth.console.oidc.issuer-uri=https://idp.example.invalid",
        "lakehouse.rest.auth.console.oidc.client-id=test",
        "lakehouse.rest.auth.console.oidc.scope=openid profile"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class IdentityProviderSettingsTests {
    private static final String BASE = "/api/management/v1/identity-provider";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void adminMayOnlyNarrowScopeAndMustSubmitCurrentRevision() throws Exception {
        long revision = call(200, "root", get(BASE)).get("revision").asLong();
        call(403, "reader", update(false, "openid", revision));
        call(400, "root", update(true, "openid email", revision));
        call(400, "root", update(true, "profile", revision));
        call(200, "root", update(false, "openid", revision));
        call(409, "root", update(true, "openid", revision));
        var saved = call(200, "root", get(BASE));
        assertEquals(false, saved.get("enabled").asBoolean());
        assertEquals("openid", saved.get("scope").asString());
        var restored = call(200, "root", update(true, "openid profile", saved.get("revision").asLong()));
        assertEquals(true, restored.get("enabled").asBoolean());
    }

    private MockHttpServletRequestBuilder update(boolean enabled, String scope, long revision) {
        return put(BASE).contentType("application/json").content("""
                {"enabled":%s,"scope":"%s","revision":%d}
                """.formatted(enabled, scope, revision));
    }

    private JsonNode call(int status, String actor, MockHttpServletRequestBuilder request) throws Exception {
        var response = mockMvc.perform(request.header("Authorization", "Bearer " + actor)).andReturn().getResponse();
        assertEquals(status, response.getStatus(), response.getContentAsString());
        return tools.jackson.databind.json.JsonMapper.builder().build().readTree(response.getContentAsString());
    }
}
