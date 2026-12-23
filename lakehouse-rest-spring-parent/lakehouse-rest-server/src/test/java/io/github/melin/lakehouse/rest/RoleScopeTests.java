package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.*;
import io.github.melin.lakehouse.rest.domain.repo.*;
import io.github.melin.lakehouse.rest.service.TokenExchangeService;
import io.github.melin.lakehouse.rest.support.*;
import io.github.melin.lakehouse.rest.dto.CommonDtos;
import io.github.melin.lakehouse.rest.dto.TypeDtos;
import io.github.melin.lakehouse.rest.paimon.dto.DatabaseDtos;
import io.github.melin.lakehouse.rest.paimon.dto.TableDtos;
import io.github.melin.lakehouse.rest.paimon.service.DatabaseService;
import io.github.melin.lakehouse.rest.paimon.service.TableService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:scoped;DB_CLOSE_DELAY=-1",
        "lakehouse.rest.auth.enabled=true", "lakehouse.rest.authorization.enabled=true",
        "lakehouse.rest.auth.role-scope-enabled=true",
        "lakehouse.rest.auth.tokens[0]=admin-static",
        "lakehouse.rest.auth.token-principals.admin-static=root",
        "lakehouse.rest.authorization.service-admins[0]=root",
        "lakehouse.rest.auth.access-token.signing-key=dGVzdC1zaWduaW5nLWtleS0zMi1ieXRlcy1sb25nISE="})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class RoleScopeTests {
    private static final String API = "/api/management/v1";
    private static final String DATA = "/v1/paimon/databases";
    private static final String TOKEN = "/api/catalog/v1/oauth/tokens";
    private static final String ALL = "PRINCIPAL_ROLE:ALL";
    private static final String ADMIN = "admin-static";
    @Autowired MockMvc mvc;
    @Autowired DatabaseService databaseService;
    @Autowired TableService tableService;
    @Autowired PrincipalRepository principals;
    @Autowired PrincipalRoleRepository roles;
    @Autowired PrincipalRoleAssignmentRepository assignments;
    @Autowired PermissionAssignmentRepository permissions;
    @Autowired CatalogRepository catalogs;
    private String id, client, reader, writer, read, write;

    @BeforeEach
    void setup() {
        id = Paging.newId();
        client = "client-" + id;
        var principal = new PrincipalEntity();
        principal.setId(id);
        principal.setName("user-" + id);
        principal.setClientId(client);
        String salt = Secrets.newSalt();
        principal.setSecretSalt(salt);
        principal.setSecretHash(Secrets.hash(salt, "fixture"));
        principal.markCreated("root", RequestContext.now());
        principals.save(principal);
        reader = role("read-" + id);
        writer = role("write-" + id);
        read = "PRINCIPAL_ROLE:read-" + id;
        write = "PRINCIPAL_ROLE:write-" + id;
        grant("role:read-" + id, "LIST");
        grant("role:write-" + id, "DROP");
        grant(principal.getName(), "DROP");
    }

    private String role(String name) {
        var role = new PrincipalRoleEntity();
        role.setId(Paging.newId());
        role.setName(name);
        role.markCreated("root", RequestContext.now());
        roles.save(role);
        var assignment = new PrincipalRoleAssignmentEntity();
        assignment.setId(Paging.newId());
        assignment.setPrincipalId(id);
        assignment.setPrincipalRoleId(role.getId());
        assignment.markCreated("root", RequestContext.now());
        assignments.save(assignment);
        return role.getId();
    }

    private void grant(String subject, String action) {
        var row = new PermissionAssignmentEntity();
        row.setId(Paging.newId());
        row.setCatalogId(catalogs.findByPrefix("paimon").orElseThrow().getId());
        row.setResourceType("CATALOG_ALL");
        row.setPrincipal(subject);
        row.setAccess(action);
        row.markCreated("root", RequestContext.now());
        permissions.save(row);
    }

    private JsonNode expect(MockHttpServletRequestBuilder request, int status) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        assertEquals(status, response.getStatus(), request.toString());
        assertThrows(IllegalStateException.class, RequestContext::realm);
        assertNull(RequestContext.roleScope());
        return Json.readTree(response.getContentAsString().isEmpty() ? "{}" : response.getContentAsString());
    }

    private MockHttpServletRequestBuilder login(String scope) {
        var request = post(TOKEN).param("client_id", client).param("client_secret", "fixture")
                .param("grant_type", "client_credentials");
        return scope == null ? request : request.param("scope", scope);
    }

    private MockHttpServletRequestBuilder exchange(String token) {
        return post("/v1/oauth/tokens").param("subject_token", token)
                .param("grant_type", TokenExchangeService.GRANT_TOKEN_EXCHANGE);
    }

    private MockHttpServletRequestBuilder bearer(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", "Bearer " + token);
    }

    private MockHttpServletRequestBuilder policy(long revision, boolean enabled) {
        return put(API + "/oauth-clients/" + client + "/policy")
                .header("Idempotency-Key", "revision-" + revision).contentType(MediaType.APPLICATION_JSON)
                .content(Json.write(Map.of("principalId", id, "roleIds", List.of(reader), "enabled", enabled,
                        "allowExchange", true, "requireDelegation", true, "maxTtlSeconds", 300,
                        "expectedRevision", revision)));
    }

    private static TypeDtos.DataField field(int id, String name, String type) {
        TypeDtos.DataField field = new TypeDtos.DataField();
        field.setId(id);
        field.setName(name);
        field.setType(type);
        return field;
    }

    @Test
    void narrowingCannotRemovePolicyInputsOrMasks() throws Exception {
        String db = "scope" + id.replace("-", "");
        databaseService.create("paimon", new DatabaseDtos.CreateDatabaseRequest(db, Map.of()));
        var schema = new TypeDtos.Schema();
        schema.getFields().add(field(0, "name", "VARCHAR(100)"));
        schema.getFields().add(field(1, "dt", "VARCHAR(100)"));
        tableService.create("paimon", db, new TableDtos.CreateTableRequest(new CommonDtos.Identifier(db, "orders"), schema));
        grant("role:read-" + id, "SELECT");
        expect(bearer(put(API + "/policies/tables/paimon/" + db + "/orders").contentType(MediaType.APPLICATION_JSON)
                .content("""
                {"rowFilter":{"op":"in","operand":{"col":"dt"},"values":{"principal_roles":true}},
                 "masks":[{"column":"name","mask":{"fn":"mask_alphanum"}}]}
                """), ADMIN), 200);
        String token = expect(login(read), 200).get("access_token").asString();
        var result = expect(bearer(get(API + "/policies/resolve").param("catalog", "paimon")
                .param("tables", db + ".orders"), token), 200).get("policies").get(0);
        assertTrue(result.get("rowFilter").toString().contains("write-" + id));
        assertTrue(result.get("masks").toString().contains("mask_alphanum"));
    }

    @Test
    void policyAndGrantChangesInvalidateTickets() throws Exception {
        String token = expect(login(read), 200).get("access_token").asString();
        grant("role:read-" + id, "SELECT");
        expect(bearer(get(DATA), token), 401);
        expect(exchange(token), 400);
        expect(bearer(policy(0, true), ADMIN), 200);
        expect(bearer(policy(1, false), ADMIN), 200);
        expect(login(read), 400);
        expect(login(ALL), 400);
    }

    @Test
    void onlyActivatedRolesGrantAccessAndExchangeCannotRestoreRoles() throws Exception {
        var combined = expect(login(write + " " + read + " " + read), 200);
        assertEquals(read + " " + write, combined.get("scope").asString());
        String token = combined.get("access_token").asString();
        var narrow = expect(exchange(token).param("scope", read), 200);
        String restricted = narrow.get("access_token").asString();
        expect(bearer(get(DATA), restricted), 200);
        expect(bearer(delete(DATA + "/missing"), restricted), 403);
        expect(bearer(get(API + "/principals"), restricted), 403);
        assertEquals(read, expect(exchange(restricted), 200).get("scope").asString());
        for (String invalid : List.of(ALL, write, read + " " + ALL, "PRINCIPAL_ROLE:", "other")) {
            assertEquals("invalid_scope", expect(exchange(restricted).param("scope", invalid), 400).get("error").asString());
        }
        expect(login(read + " PRINCIPAL_ROLE:unknown"), 400);
        expect(login(read).param("scope", ALL), 400);
        roles.deleteById(reader);
        role("read-" + id);
        expect(bearer(get(DATA), restricted), 401);
        expect(exchange(restricted), 400);
    }

    @Test
    void managedCeilingAndRevocationAreAuthoritative() throws Exception {
        String old = expect(login(null), 200).get("access_token").asString();
        var assigned = expect(bearer(get(API + "/oauth-clients/" + client + "/roles"), ADMIN), 200);
        assertEquals(id, assigned.get("principalId").asString());
        assertEquals("read-" + id, assigned.get("rolesById").get(reader).asString());
        expect(login(read).param("subject_token", old), 400);
        expect(bearer(policy(0, true), old), 403);
        expect(bearer(policy(0, true), ADMIN), 200);
        expect(bearer(policy(0, true), ADMIN), 200);
        expect(bearer(policy(0, false), ADMIN), 409);
        expect(bearer(policy(9, true), ADMIN), 412);
        expect(bearer(get(DATA), old), 401);
        expect(exchange(old), 400);
        expect(login(null), 400);
        expect(login(ALL), 400);
        expect(login(read), 400);
        long end = System.currentTimeMillis() / 1000 + 120;
        String path = API + "/delegations/" + id;
        var input = Json.write(Map.of("clientId", client, "principalId", id, "roleIds", List.of(reader),
                "expiresAt", end, "policyRevision", 1));
        for (int i = 0; i < 2; i++) {
            expect(bearer(put(path).header("Idempotency-Key", "create").contentType(MediaType.APPLICATION_JSON)
                    .content(input), ADMIN), 200);
        }
        expect(login(write).param("delegation_id", id), 400);
        String token = expect(login(read).param("delegation_id", id), 200).get("access_token").asString();
        expect(bearer(get(DATA), token), 200);
        String renewed = expect(exchange(token), 200).get("access_token").asString();
        assertTrue(Jwt.decode(renewed).numericClaim("exp") <= end);
        expect(exchange(token).param("delegation_id", "other"), 400);
        for (int i = 0; i < 2; i++) {
            expect(bearer(delete(path).header("Idempotency-Key", "delete"), ADMIN), 200);
        }
        assertTrue(expect(bearer(put(path).header("Idempotency-Key", "create").contentType(MediaType.APPLICATION_JSON)
                .content(input), ADMIN), 200).get("revoked").asBoolean());
        expect(bearer(get(DATA), token), 401);
        expect(bearer(get(DATA), renewed), 401);
        assertEquals("invalid_grant", expect(exchange(renewed), 400).get("error").asString());
        expect(login(read).param("delegation_id", id), 400);
    }
}
