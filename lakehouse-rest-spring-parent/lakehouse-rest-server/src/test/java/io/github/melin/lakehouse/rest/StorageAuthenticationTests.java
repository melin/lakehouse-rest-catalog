package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;

import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.dto.StorageDtos.StorageConfigInfo;
import io.github.melin.lakehouse.rest.support.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StorageAuthenticationTests {
    private final RestServerProperties properties = new RestServerProperties();
    private final RestServerProperties.Authentication policy = properties.getStorage().getAuthentication();
    private static final String ROLE = "arn:aws:iam::123456789012:role/team";
    private static final String CONFIG = """
            {"storageType":"S3","storageVendor":"AWS","region":"us-east-1",
            "allowedLocations":["s3://warehouse/team/data/"],"authMethod":"ASSUME_ROLE",
            "credentialSource":"WORKLOAD_IDENTITY","roleArn":"arn:aws:iam::123456789012:role/team"}
            """;

    @Test
    void camNeedsExplicitOptInAndRejectsLegacyRoleInjection() {
        var option = StorageAuthentication.capabilities(properties).methods().stream()
                .filter(m -> "CAM_ROLE".equals(m.authMethod())).findFirst().orElseThrow();
        assertFalse(option.enabled());
        assertEquals(List.of("roleArn"), option.requiredFields());
        assertThrows(ApiException.class, () -> check("""
                {"storageType":"COS","allowedLocations":["cosn://warehouse-1250000000/team/"],"roleArn":"hidden"}
                """));
    }

    @Test
    void obsAgencyIsOptInAndHiddenAgencyFieldsAreRejected() {
        var option = StorageAuthentication.capabilities(properties).methods().stream()
                .filter(m -> "OBS_AGENCY".equals(m.authMethod())).findFirst().orElseThrow();
        assertFalse(option.enabled());
        assertEquals(List.of("domainId", "agencyName"), option.requiredFields());
        assertThrows(ApiException.class, () -> check("""
                {"storageType":"OBS","allowedLocations":["obs://warehouse/team/"],"agencyName":"hidden"}
                """));
    }

    private void enable() {
        policy.setAllowWorkloadIdentity(true);
        policy.setWorkloadProvider("IRSA");
        policy.setRoleLocations(Map.of(ROLE, List.of("s3://warehouse/team/")));
    }

    private void check(String json) {
        var c = Json.read(json, StorageConfigInfo.class);
        StorageConfigs.validate(c);
        StorageAuthentication.checkDraft(c, null, properties);
    }

    @Test
    void workloadNeedsExplicitRoleAndLocationAuthorization() {
        assertThrows(ApiException.class, () -> check(CONFIG));
        enable();
        check(CONFIG);
        assertThrows(ApiException.class, () -> check(CONFIG.replace("team/data", "team2/data")));
        assertThrows(ApiException.class, () -> check(CONFIG.replace("role/team", "role/other")));
        assertThrows(ApiException.class, () -> check(CONFIG.replace("team/data", "team/../other")));
        assertThrows(ApiException.class, () -> check(CONFIG.replace("{", "{\"stsEndpoint\":\"https://custom.example.org\",")));
        properties.getCredential().setRequireCatalogSigner(true);
        assertThrows(ApiException.class, () -> check(CONFIG));
    }

    @Test
    void explicitModeSurvivesCopiesAndCannotInheritSecrets() {
        enable();
        var c = Json.read(CONFIG, StorageConfigInfo.class);
        var copy = StorageConfigs.withoutSecrets(StorageConfigs.normalize(c, null));
        assertEquals(c, Json.read(Json.write(copy), StorageConfigInfo.class));
        assertFalse(StorageAuthentication.sameIdentity(c,
                Json.read(CONFIG.replace("WORKLOAD_IDENTITY", "ACCESS_KEY"), StorageConfigInfo.class)));
        assertThrows(ApiException.class, () -> check(CONFIG.replace("ASSUME_ROLE", "ACCESS_KEY")));
        assertThrows(ApiException.class, () -> check(CONFIG.replace("{", "{\"stsUnavailable\":true,")));
        assertThrows(ApiException.class, () -> check(CONFIG.replace("{", "{\"noInlinePolicy\":true,")));
        assertThrows(ApiException.class, () -> StorageAuthentication.rejectUnsignedRole(c));
    }

    @Test
    void endpointNeedsExactAuthorization() {
        properties.getStorage().setCredentialSecretKey("test");
        String json = """
                {"storageType":"S3","storageVendor":"MINIO","authMethod":"ACCESS_KEY",
                 "allowedLocations":["s3://warehouse/team/"],"region":"us-east-1",
                 "endpoint":"https://minio.example.org","accessKeyId":"example","secretAccessKey":"example"}
                """;
        assertThrows(ApiException.class, () -> check(json));
        policy.setAllowCustomEndpoint(true);
        policy.setAllowedEndpoints(List.of("https://minio.example.org"));
        check(json);
        assertThrows(ApiException.class, () -> check(json.replace(".org", ".org.other")));
        policy.setAllowStaticCredentials(false);
        assertThrows(ApiException.class, () -> check(json));
    }
}
