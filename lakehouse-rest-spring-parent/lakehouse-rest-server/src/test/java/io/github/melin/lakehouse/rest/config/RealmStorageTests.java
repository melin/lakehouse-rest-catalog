package io.github.melin.lakehouse.rest.config;

import static org.junit.jupiter.api.Assertions.*;

import io.github.melin.lakehouse.rest.RealmMinioProbe;
import io.github.melin.lakehouse.rest.dto.StorageDtos.AwsStorageConfigInfo;
import io.github.melin.lakehouse.rest.service.AwsSdkAssumeRoleClient;
import io.github.melin.lakehouse.rest.service.AssumeRoleClient;
import io.github.melin.lakehouse.rest.service.AssumeRoleCommand;
import io.github.melin.lakehouse.rest.service.CredentialScope;
import io.github.melin.lakehouse.rest.service.DefaultStorageCredentialManager;
import io.github.melin.lakehouse.rest.service.OssStsPolicy;
import io.github.melin.lakehouse.rest.service.S3SessionPolicy;
import io.github.melin.lakehouse.rest.service.S3TokenCredentialProvider;
import io.github.melin.lakehouse.rest.service.StorageCredentialCache;
import io.github.melin.lakehouse.rest.service.StsSession;
import io.github.melin.lakehouse.rest.service.ThrottlingGuard;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.AuthenticatedToken;
import io.github.melin.lakehouse.rest.support.CredentialCipher;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.StorageAuthentication;
import io.github.melin.lakehouse.rest.support.RoleScope;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class RealmStorageTests {
    private final RealmContext a = new RealmContext(UUID.randomUUID(), 1, 1);
    private final RealmContext b = new RealmContext(UUID.randomUUID(), 1, 1);
    private final RestServerProperties properties = new RestServerProperties();
    private final CredentialCipher cipher;
    private final AtomicReference<AssumeRoleCommand> last = new AtomicReference<>();
    private final long now = Instant.now().getEpochSecond();
    private final String root = "s3://bucket/a";
    private final String table = root + "/orders";

    RealmStorageTests() {
        properties.getStorage().setCredentialSecretKey("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=");
        cipher = new CredentialCipher(properties);
        properties.getCredential().setProviders(List.of("s3-token"));
        properties.getCredential().setRealmRoots(Map.of(
                a.instanceId() + "-1", List.of(root), b.instanceId() + "-1", List.of("s3://bucket/b")));
    }

    @Test
    void scopedIdentityCannotChangeSecretsThroughService() {
        login(a, "limited", now + 1200, now + 1800);
        var principals = org.mockito.Mockito.mock(io.github.melin.lakehouse.rest.domain.repo.PrincipalRepository.class);
        var service = new io.github.melin.lakehouse.rest.service.PrincipalService(principals, null, null, null);
        assertEquals(403, assertThrows(ApiException.class, () -> service.rotate("user")).getStatus());
        assertEquals(403, assertThrows(ApiException.class, () -> service.reset("user", null)).getStatus());
        org.mockito.Mockito.verifyNoInteractions(principals);
    }

    @Test
    void legacyEndpointRequiresBothRealmAndStsPermission() {
        var rules = properties.getStorage().getAuthentication();
        var realm = new RealmContext(UUID.randomUUID(), 3, 1, "BLUE");
        RequestContext.bindRealm(realm);
        String origin = "http://rustfs.internal:9000";
        var config = Json.read("""
                {"storageType":"S3","endpoint":"%s","stsEndpoint":"%s"}
                """.formatted(origin, origin), AwsStorageConfigInfo.class);
        rules.setAllowCustomEndpoint(true);
        rules.setAllowedEndpoints(List.of(origin));
        rules.setAllowHttpEndpoint(true);
        assertThrows(ApiException.class, () -> StorageAuthentication.check(config, properties));
        rules.setRealmEndpoints(Map.of(realm.instanceId() + "-3", List.of(origin)));
        assertThrows(ApiException.class, () -> StorageAuthentication.check(config, properties));
        rules.setAllowedStsEndpoints(List.of(origin));
        StorageAuthentication.check(config, properties);
        rules.setAllowHttpEndpoint(false);
        assertThrows(ApiException.class, () -> StorageAuthentication.check(config, properties));
        rules.setAllowHttpEndpoint(true);
        RequestContext.clear();
        RequestContext.bindRealm(new RealmContext(realm.instanceId(), 4, 1, "GREEN"));
        assertThrows(ApiException.class, () -> StorageAuthentication.check(config, properties));
    }

    @AfterEach
    void clear() {
        RequestContext.clear();
    }

    @Test
    void memberNeedsAllocatedRootsEvenForAnUnscopedLogin() {
        var member = new RealmContext(a.instanceId(), 2, 2, "TEAM_A");
        RequestContext.bindRealm(member);
        properties.getCredential().setRealmRoots(Map.of());
        var service = manager(member, this::issue);
        assertThrows(ApiException.class, () -> service.vend(storage(root, false, true), "id", table, true));
        assertNull(last.get());
    }

    @Test
    void localMemberChecksRootAndDoesNotIssueKeys(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        var member = new RealmContext(a.instanceId(), 2, 2, "TEAM_A");
        RequestContext.bindRealm(member);
        var own = java.nio.file.Files.createDirectory(dir.resolve("a"));
        var foreign = java.nio.file.Files.createDirectory(dir.resolve("b"));
        java.nio.file.Files.createSymbolicLink(own.resolve("outside"), foreign);
        properties.getCredential().setRealmRoots(Map.of(member.instanceId() + "-2", List.of(own.toUri().toString())));
        var service = manager(member, this::issue);
        var config = io.github.melin.lakehouse.rest.support.StorageConfigs.fileStorage(own.toUri().toString());
        assertTrue(service.vend(config, "id", own.resolve("orders").toUri().toString(), true).token().isEmpty());
        for (var path : List.of(foreign, own.resolve("outside/orders"), own.resolve("../b"))) {
            assertThrows(ApiException.class, () -> service.vend(config, "id", path.toUri().toString(), true));
        }
    }

    private void login(RealmContext realm, String delegation, long deadline, long expiry) {
        RequestContext.bindRealm(realm);
        var role = new RoleScope.Role("1", "reader", "membership", "digest");
        var scope = new RoleScope("principal", "client", List.of(role), 1,
                delegation, deadline, realm.instanceId().toString(), 1, 1);
        RequestContext.setAuthenticated(new AuthenticatedToken("user", expiry * 1000, scope));
    }

    private AwsStorageConfigInfo storage(String location, boolean skipPolicy, boolean signer) {
        return new AwsStorageConfigInfo(List.of(location), null, "arn:aws:iam::123:role/reader",
                null, null, null, null, "us-east-1", null, null, null, skipPolicy, null, null, null,
                signer ? "fixture-key" : null, signer ? cipher.seal("fixture-secret") : null);
    }

    private DefaultStorageCredentialManager manager(RealmContext realm, AssumeRoleClient sts) {
        var provider = new S3TokenCredentialProvider(properties, cipher, sts);
        return new DefaultStorageCredentialManager(properties, cipher, List.of(provider),
                new ThrottlingGuard(properties), realm);
    }

    private StsSession issue(AssumeRoleCommand command) {
        last.set(command);
        return new StsSession("temporary", "temporary-secret", "token", Instant.now().plus(command.duration()));
    }

    @Test
    void allocationsRejectOverlapsAcrossInstancesBeforeServing() {
        for (String other : List.of("s3a://bucket/a/", "s3://bucket/a/x", "s3://bucket")) {
            properties.getCredential().setRealmRoots(Map.of(
                    a.instanceId() + "-1", List.of(root), b.instanceId() + "-1", List.of(other)));
            assertThrows(IllegalArgumentException.class, () -> manager(a, this::issue));
        }
    }

    @Test
    void sameRoleCannotCrossAllocatedRootOrEscapeCatalog() {
        var first = manager(a, this::issue);
        var second = manager(b, this::issue);
        login(a, "grant", now + 1800, now + 3600);
        var config = storage(root, false, true);
        for (String path : List.of("s3://bucket", "s3://other/a/t", "s3://bucket/ab/t", "s3://bucket/b/t",
                root + "/../b", root + "/./t", root + "//t", root + "/%252e%252e", root + "/%2Ft",
                root + "/x*", root + "/t?x", root + "/t#x", root + "/${aws:username}", "oss://bucket/a/t")) {
            assertThrows(ApiException.class, () -> first.vend(config, "id", path, true), path);
        }
        assertThrows(ApiException.class, () -> first.vendForCatalog(config, "id", List.of(root, "s3://bucket/b"), false));
        assertThrows(ApiException.class, () -> first.vend(storage(root, true, true), "id", table, false));
        assertThrows(ApiException.class, () -> first.vend(storage(root, false, false), "id", table, false));
        assertThrows(ApiException.class, () -> second.vend(config, "id", table, false));
        login(b, "grant", now + 1800, now + 3600);
        assertThrows(ApiException.class, () -> second.vend(config, "id", table, false));
        assertNull(last.get());
        assertTrue(second.vend(storage("s3://bucket/b", false, true), "id", "s3a://bucket/b/orders", false).shortLived());
        assertFalse(last.get().policy().contains("s3:PutObject"));
    }

    @Test
    void deadlineBoundsRealRequestAndCloudResponse() {
        var config = storage(root, false, true);
        var first = manager(a, this::issue);
        login(a, "grant", now + 600, now + 3600);
        assertThrows(ApiException.class, () -> first.vend(config, "id", table, false));
        assertNull(last.get());
        login(a, "grant", now + 1800, now + 1100);
        var ticket = first.vend(config, "id", table, false);
        assertTrue(last.get().duration().toSeconds() <= 1095);
        assertTrue(ticket.expireTimeInMs() <= (now + 1100) * 1000);
        var overrun = manager(a, command -> new StsSession("id", "secret", "token", Instant.ofEpochSecond(now + 1101)));
        assertThrows(ApiException.class, () -> overrun.vend(config, "id", table, false));
        login(a, "grant", now + 1000, now + 3600);
        var cache = new StorageCredentialCache(properties);
        cache.put("old", ticket, System.currentTimeMillis());
        assertThrows(ApiException.class, () -> cache.resolve("old", () -> fail("不应重新签发")));
    }

    @Test
    void cacheAndInflightKeysSeparateRealmsAndDelegationsAndHideSecrets() {
        var storage = storage(root, false, true);
        var ordinary = StorageCredentialCache.key("catalog-1", storage, table);
        login(a, "grant", now + 1800, now + 3600);
        String key = StorageCredentialCache.key("catalog-1", storage, table);
        String serverKey = StorageCredentialCache.catalogKey("catalog-1", storage, false);
        assertFalse(key.contains("fixture-key"));
        assertNotEquals(ordinary, key);
        assertNotEquals(serverKey, key);
        assertNotEquals(StorageCredentialCache.key("catalog-1", storage, table, true), key);
        login(a, "another", now + 1800, now + 3600);
        assertNotEquals(key, StorageCredentialCache.key("catalog-1", storage, table));
        login(b, "grant", now + 1800, now + 3600);
        assertNotEquals(key, StorageCredentialCache.key("catalog-1", storage, table));
        assertNotEquals(serverKey, StorageCredentialCache.catalogKey("catalog-1", storage, false));
    }

    @Test
    void listingDoesNotCombineDifferentBucketsOrMatchSiblingNames() {
        var scopes = CredentialScope.resolveAll(List.of("s3://first/orders", "s3://second/billing"), false);
        for (var policy : List.of(S3SessionPolicy.build(scopes), OssStsPolicy.build(scopes))) {
            var statements = Json.readTree(policy).get("Statement");
            assertEquals(3, statements.size());
            assertTrue(statements.get(1).toString().contains("orders/*"));
            assertFalse(statements.get(1).toString().contains("billing"));
            assertTrue(statements.get(2).toString().contains("billing/*"));
            assertFalse(statements.get(2).toString().contains("orders"));
            assertFalse(policy.contains("GetBucketLocation"));
            assertFalse(policy.contains("\"orders\""));
        }
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "REALM_TEST_MINIO", matches = ".+")
    void sameRoleOnTwoInstancesGetsDisjointMinioSessions() throws Exception {
        var endpoint = RealmMinioProbe.endpoint();
        var policy = properties.getStorage().getAuthentication();
        policy.setAllowHttpEndpoint(true);
        policy.setAllowCustomEndpoint(true);
        policy.setAllowedEndpoints(List.of(endpoint));
        policy.setAllowedStsEndpoints(List.of(endpoint));
        var sts = new AwsSdkAssumeRoleClient();
        String key = "t/check-" + UUID.randomUUID();
        for (var realm : List.of(a, b)) {
            login(realm, "same-grant", now + 1200, now + 1800);
            String own = realm.equals(a) ? "a/" : "b/";
            String other = realm.equals(a) ? "b/" : "a/";
            String location = "s3://realm-probe/" + own;
            properties.getCredential().setRealmRoots(Map.of(
                    a.instanceId() + "-1", List.of("s3://realm-probe/a"),
                    b.instanceId() + "-1", List.of("s3://realm-probe/b")));
            var config = new AwsStorageConfigInfo(List.of(location), null, "arn:aws:iam::123456789012:role/test",
                    null, null, null, null, "us-east-1", endpoint, endpoint, false, false, null, true, null,
                    System.getenv("REALM_TEST_ACCESS"), cipher.seal(System.getenv("REALM_TEST_SECRET")));
            var manager = manager(realm, sts);
            var read = manager.vend(config, "same-id", location + "t", false).token();
            RealmMinioProbe.check(read, true, "head-object", own + "t/x");
            RealmMinioProbe.check(read, true, "list-objects-v2", own + "t/");
            RealmMinioProbe.check(read, false, "list-objects-v2", own + "t");
            RealmMinioProbe.check(read, false, "head-object", other + "t/x");
            RealmMinioProbe.check(read, false, "put-object", own + key);
            var write = manager.vend(config, "same-id", location + "t", true).token();
            RealmMinioProbe.check(write, false, "put-object", other + key);
            RealmMinioProbe.check(write, true, "put-object", own + key);
            RealmMinioProbe.check(write, true, "delete-object", own + key);
        }
    }
}
