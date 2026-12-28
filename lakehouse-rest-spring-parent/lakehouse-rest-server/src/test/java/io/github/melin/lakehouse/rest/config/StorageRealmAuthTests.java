package io.github.melin.lakehouse.rest.config;

import static org.junit.jupiter.api.Assertions.*;

import io.github.melin.lakehouse.rest.support.StorageAuthentication;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class StorageRealmAuthTests {
    private final RestServerProperties deployment = new RestServerProperties();
    private final RestServerProperties.Authentication policy = deployment.getStorage().getAuthentication();
    private final UUID instance = UUID.randomUUID();
    private static final String ROLE = "arn:aws:iam::123456789012:role/team";

    @AfterEach
    void clear() {
        RequestContext.clear();
    }

    @Test
    void managedTenantsOnlySeeTheirGrantedCloudIdentity() {
        policy.setAllowWorkloadIdentity(true);
        policy.setGkeWorkloadIdentity(true);
        policy.setAzureManagedIdentity(true);
        deployment.getCredential().setProviders(List.of("gcs-downscope", "azure-sas"));
        policy.setRoleLocations(Map.of("GKE_WORKLOAD_IDENTITY", List.of("gs://warehouse/team/"),
                "AZURE_MANAGED_IDENTITY", List.of("abfss://data@acct.dfs.core.windows.net/team/")));
        policy.setTenantRoles(Map.of(instance + "-2", List.of("GKE_WORKLOAD_IDENTITY")));
        RequestContext.bindRealm(new RealmContext(instance, 2, 1, "TEAM_A"));
        var methods = StorageAuthentication.capabilities(deployment).methods();
        assertTrue(methods.stream().anyMatch(m -> m.enabled() && m.authMethod().equals("WORKLOAD_IDENTITY")));
        assertFalse(methods.stream().anyMatch(m -> m.enabled() && m.authMethod().equals("MANAGED_IDENTITY")));
        RequestContext.bindRealm(new RealmContext(instance, 3, 1, "TEAM_B"));
        assertFalse(StorageAuthentication.capabilities(deployment).methods().stream()
                .anyMatch(m -> m.enabled() && m.authMethod().equals("WORKLOAD_IDENTITY")));
    }

    private boolean offered() {
        return StorageAuthentication.capabilities(deployment).methods().stream().anyMatch(m ->
                m.enabled() && m.storageType().equals("S3") && m.credentialSources().contains("WORKLOAD_IDENTITY"));
    }

    @Test
    void ordinaryRealmUsesDeploymentGrantAndManagedRealmsRequireOwnGrant() {
        policy.setAllowWorkloadIdentity(true);
        policy.setWorkloadProvider("IRSA");
        policy.setRoleLocations(Map.of(ROLE, List.of("s3://warehouse/team/")));
        RequestContext.bindRealm(new RealmContext(instance, 1, 1));
        assertTrue(offered());
        RequestContext.bindRealm(new RealmContext(instance, 2, 1, "TEAM_A"));
        assertFalse(offered());
        policy.setTenantRoles(Map.of(instance + "-2", List.of(ROLE)));
        assertTrue(offered());
        RequestContext.bindRealm(new RealmContext(instance, 3, 1, "TEAM_B"));
        assertFalse(offered());
        RequestContext.clear();
        assertFalse(offered());
    }
}
