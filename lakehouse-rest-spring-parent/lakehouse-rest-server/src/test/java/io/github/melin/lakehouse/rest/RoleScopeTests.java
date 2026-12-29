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
        "lakehouse.rest.storage.credential-secret-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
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
    @Autowired OAuthBindingRepository bindings;
    @Autowired PrincipalRoleRepository roles;
    @Autowired PrincipalRoleAssignmentRepository assignments;
    @Autowired PermissionAssignmentRepository permissions;
    @Autowired CatalogRepository catalogs;
    @Autowired DatabaseRepository databases;
    @Autowired TableRepository tables;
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
        grant("paimon", subject, action);
    }

    private void grant(String prefix, String subject, String action) {
        var row = new PermissionAssignmentEntity();
        row.setId(Paging.newId());
        row.setCatalogId(catalogs.findByPrefix(prefix).orElseThrow().getId());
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
                        "allowExchange", true, "requireDelegation", true, "maxTtlSeconds", 1500,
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
    void existingTokensObserveDisableAndNewPolicyOnTheNextRequest() throws Exception {
        String plain = expect(login(null), 200).get("access_token").asString();
        String scoped = expect(login(read), 200).get("access_token").asString();
        expect(bearer(get(DATA), plain), 200);
        expect(bearer(get(DATA), scoped), 200);
        var owner = principals.findById(id).orElseThrow();
        owner.setDisabled(true);
        owner = principals.saveAndFlush(owner);
        for (String token : List.of(plain, scoped)) {
            expect(bearer(get(DATA), token), 401);
            expect(exchange(token), 400);
        }
        owner.setDisabled(false);
        principals.saveAndFlush(owner);
        expect(bearer(get(DATA), plain), 200);
        expect(bearer(policy(0, true), ADMIN), 200);
        expect(bearer(get(DATA), plain), 401);
        expect(exchange(plain), 400);
    }

    @Test
    void unrelatedBindingDoesNotAuthorizeAStalePrincipalOrBlockTheCurrentOne() throws Exception {
        String plain = expect(login(null), 200).get("access_token").asString();
        String name = "user-" + id;
        var other = new OAuthBindingEntity();
        other.setKey(Paging.newId());
        other.setPayload("{}");
        bindings.saveAndFlush(other);
        assertTrue(principals.findTokenStateByName(name).orElseThrow().hasBindings());
        expect(bearer(get(DATA), plain), 200);
        assertFalse(principals.activeWithoutPolicy(name, Paging.newId(), "missing"));
        assertFalse(principals.activeWithoutPolicy(name, id, other.getKey()));
        assertFalse(principals.activeWithoutPolicy("other-" + id, id, "missing"));
        var principal = principals.findById(id).orElseThrow();
        principal.setDisabled(true);
        principals.saveAndFlush(principal);
        assertFalse(principals.activeWithoutPolicy(name, id, "missing"));
        expect(bearer(get(DATA), plain), 401);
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

    @Test
    void scopedAdminStillNeedsCredentialPermission(
            @Autowired io.github.melin.lakehouse.rest.config.RestServerProperties settings) throws Exception {
        String token = expect(login(read), 200).get("access_token").asString();
        var authorization = settings.getAuthorization();
        var original = authorization.getServiceAdmins();
        try {
            authorization.setServiceAdmins(List.of("root", "user-" + id));
            expect(bearer(get(DATA + "/sales/tables/orders/token"), token), 403);
        } finally {
            authorization.setServiceAdmins(original);
        }
    }

    @Test
    void scopedTokenCannotRotateOrResetEvenWhenAdminCheckIsDisabled(
            @Autowired io.github.melin.lakehouse.rest.config.RestServerProperties settings) throws Exception {
        String token = expect(login(read), 200).get("access_token").asString();
        var before = principals.findById(id).orElseThrow();
        var authorization = settings.getAuthorization();
        boolean enabled = authorization.isEnabled();
        try {
            for (boolean mode : List.of(true, false)) {
                authorization.setEnabled(mode);
                // 授权关闭后 Scoped Token 在认证阶段已失效。
                int denied = mode ? 403 : 401;
                for (String name : List.of(before.getName(), "root")) {
                    String url = API + "/principals/" + name;
                    expect(bearer(post(url + "/rotate"), token), denied);
                    expect(bearer(post(url + "/reset").contentType(MediaType.APPLICATION_JSON).content("{}"), token), denied);
                }
            }
        } finally {
            authorization.setEnabled(enabled);
        }
        var after = principals.findById(id).orElseThrow();
        assertEquals(before.getSecretHash(), after.getSecretHash());
        assertEquals(before.getClientId(), after.getClientId());
        assertEquals(before.getEntityVersion(), after.getEntityVersion());
        expect(login(read), 200);
        expect(bearer(post(API + "/principals/" + before.getName() + "/rotate"), ADMIN), 200);
        assertNotEquals(before.getSecretHash(), principals.findById(id).orElseThrow().getSecretHash());
    }

    /** 默认测试用本机 STS 应答，显式设置测试端点后改用隔离 MinIO 及真实 AWS CLI。 */
    @Test
    void storageRefreshRechecksDelegationBeforeReturningCachedTicket(
            @Autowired io.github.melin.lakehouse.rest.config.RestServerProperties settings) throws Exception {
        String endpoint = System.getenv("REALM_TEST_MINIO");
        var fake = com.sun.net.httpserver.HttpServer.create();
        var issued = new java.util.concurrent.atomic.AtomicInteger();
        var policy = settings.getStorage().getAuthentication();
        var endpoints = policy.getAllowedEndpoints();
        var issuers = policy.getAllowedStsEndpoints();
        boolean custom = policy.isAllowCustomEndpoint();
        boolean http = policy.isAllowHttpEndpoint();
        try {
            String access = "fixture-access";
            String secret = "fixture-secret";
            if (endpoint == null) {
                fake.bind(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
                fake.createContext("/", exchange -> {
                    try (exchange) {
                        exchange.getRequestBody().readAllBytes();
                        int sequence = issued.incrementAndGet();
                        String xml = """
                                <AssumeRoleResponse xmlns="https://sts.amazonaws.com/doc/2011-06-15/">
                                  <AssumeRoleResult><Credentials><AccessKeyId>session-%d</AccessKeyId>
                                  <SecretAccessKey>test-secret</SecretAccessKey><SessionToken>test-token</SessionToken>
                                  <Expiration>%s</Expiration></Credentials></AssumeRoleResult>
                                </AssumeRoleResponse>
                                """.formatted(sequence, java.time.Instant.now().plusSeconds(900));
                        byte[] output = xml.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                        exchange.sendResponseHeaders(200, output.length);
                        exchange.getResponseBody().write(output);
                    }
                });
                fake.start();
                endpoint = "http://127.0.0.1:" + fake.getAddress().getPort();
            } else {
                endpoint = RealmMinioProbe.endpoint();
                access = System.getenv("REALM_TEST_ACCESS");
                secret = System.getenv("REALM_TEST_SECRET");
            }
            policy.setAllowedEndpoints(List.of(endpoint));
            policy.setAllowedStsEndpoints(List.of(endpoint));
            policy.setAllowHttpEndpoint(true);
            policy.setAllowCustomEndpoint(true);
            String prefix = "realm-probe";
            var config = Map.of("storageType", "S3", "allowedLocations", List.of("s3://realm-probe/a/"),
                    "region", "us-east-1", "endpoint", endpoint, "stsEndpoint", endpoint, "pathStyleAccess", true,
                    "roleArn", "arn:aws:iam::123456789012:role/test", "accessKeyId", access, "secretAccessKey", secret);
            expect(bearer(post(API + "/catalogs").contentType(MediaType.APPLICATION_JSON).content(Json.write(
                    Map.of("catalog", Map.of("type", "INTERNAL", "name", prefix, "storageConfigInfo", config)))),
                    ADMIN), 201);
            var catalog = catalogs.findByPrefix(prefix).orElseThrow();
            var db = new DatabaseEntity();
            db.setId(Paging.newId());
            db.setCatalogId(catalog.getId());
            db.setName("a");
            db.setLocation("s3://realm-probe/a");
            databases.save(db);
            var table = new TableEntity();
            table.setId(Paging.newId());
            table.setCatalogId(catalog.getId());
            table.setDatabaseId(db.getId());
            table.setName("t");
            table.setPath("s3://realm-probe/a/t");
            table.setSchemaDoc("{\"fields\":[{\"id\":0,\"name\":\"id\",\"type\":\"BIGINT NOT NULL\"}]}");
            tables.save(table);
            grant(prefix, "role:read-" + id, "USE_CREDENTIAL");
            expect(bearer(policy(0, true), ADMIN), 200);
            long end = System.currentTimeMillis() / 1000 + 1200;
            String path = API + "/delegations/" + id;
            String url = "/v1/" + prefix + "/databases/a/tables/t/token";
            String first = null;
            for (int i = 0; i < 2; i++) {
                var input = Map.of("clientId", client, "principalId", id, "roleIds", List.of(reader),
                        "expiresAt", end, "policyRevision", 1);
                expect(bearer(put(path + i).header("Idempotency-Key", "storage")
                        .contentType(MediaType.APPLICATION_JSON).content(Json.write(input)), ADMIN), 200);
                String jwt = expect(login(read).param("delegation_id", id + i), 200).get("access_token").asString();
                JsonNode token = expect(bearer(get(url), jwt), 200).get("token");
                assertTrue(token.get("s3.session-token-expires-at-ms").asLong() <= end * 1000);
                String session = token.get("s3.access-key-id").asString();
                assertFalse(session.equals(access) || session.equals(first));
                first = session;
                assertTrue(session.equals(expect(bearer(get(url), jwt), 200).get("token").get("s3.access-key-id").asString()));
                expect(bearer(delete(path + i).header("Idempotency-Key", "revoke"), ADMIN), 200);
                expect(bearer(get(url), jwt), 401);
                expect(exchange(jwt), 400);
                if (System.getenv("REALM_TEST_MINIO") != null) {
                    // 已签发的云票不随目录撤权自动撤销。仅访问预置的隔离测试对象。
                    var credentials = Map.of("s3.access-key-id", session,
                            "s3.secret-access-key", token.get("s3.secret-access-key").asString(),
                            "s3.session-token", token.get("s3.session-token").asString());
                    RealmMinioProbe.check(credentials, true, "head-object", "a/t/x");
                    RealmMinioProbe.check(credentials, false, "head-object", "a/twin/x");
                    RealmMinioProbe.check(credentials, false, "head-object", "b/t/x");
                }
            }
            if (System.getenv("REALM_TEST_MINIO") == null) {
                assertEquals(2, issued.get());
            }
        } finally {
            policy.setAllowedEndpoints(endpoints);
            policy.setAllowedStsEndpoints(issuers);
            policy.setAllowHttpEndpoint(http);
            policy.setAllowCustomEndpoint(custom);
            if (fake.getAddress() != null) {
                fake.stop(0);
            }
        }
    }
}
