package io.github.melin.lakehouse.rest.service.exec;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.service.TokenAuthenticationService;
import io.github.melin.lakehouse.rest.service.submit.Fabric8JobSubmitter;
import io.github.melin.lakehouse.rest.service.submit.OptimizationJobSubmitter.SubmissionRequest;
import io.github.melin.lakehouse.rest.support.AuthenticatedToken;
import io.github.melin.lakehouse.rest.support.ProbeReason;
import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ExecutionCatalogAuthTests {

    @Test
    void requiresCurrentIdentityWithoutLeakingRejectedToken() {
        var properties = new RestServerProperties();
        var tokens = mock(TokenAuthenticationService.class);
        var service = new ExecutionClusterService(null, null, null, null, Clock.systemUTC(), properties, tokens);
        var cluster = mock(ResolvedCluster.class);
        properties.getAuth().setEnabled(false);
        service.requireCatalogAuthentication(cluster);
        verifyNoInteractions(tokens);

        properties.getAuth().setEnabled(true);
        assertEquals(ProbeReason.CREDENTIAL_UNAVAILABLE, assertThrows(ExecutionProbeException.class,
                () -> service.requireCatalogAuthentication(cluster)).reason());
        when(cluster.catalogToken()).thenReturn("test-expired-token");
        when(tokens.rejectionOf("test-expired-token")).thenReturn(TokenAuthenticationService.Rejection.EXPIRED);
        var failure = assertThrows(ExecutionProbeException.class, () -> service.requireCatalogAuthentication(cluster));
        assertEquals(ProbeReason.CREDENTIAL_INVALID, failure.reason());
        assertEquals("执行器 Catalog 数据面令牌已过期", failure.getMessage());
        assertFalse(failure.fix().contains("test-expired-token"));
        when(cluster.catalogToken()).thenReturn("fresh");
        when(tokens.authenticate("fresh")).thenReturn(Optional.of(new AuthenticatedToken("executor", null)));
        assertDoesNotThrow(() -> service.requireCatalogAuthentication(cluster));
    }

    @Test
    void checksBeforeCreationButStillAdoptsAnExistingJob() {
        var clusters = mock(ExecutionClusterService.class);
        var cluster = mock(ResolvedCluster.class);
        var client = mock(KubernetesClient.class, RETURNS_DEEP_STUBS);
        var lease = mock(ExecutionClientFactory.Lease.class);
        when(lease.client()).thenReturn(client);
        when(clusters.borrowForSubmission("catalog")).thenReturn(
                new ExecutionClusterService.SubmissionClient(cluster, lease));
        when(cluster.namespace()).thenReturn("test");
        var operations = client.batch().v1().jobs();
        var jobs = mock(io.fabric8.kubernetes.client.dsl.NonNamespaceOperation.class);
        var resource = mock(io.fabric8.kubernetes.client.dsl.ScalableResource.class);
        doReturn(jobs).when(operations).inNamespace("test");
        doReturn(resource).when(jobs).withName("paimon-optimize-id");
        when(resource.get()).thenReturn(null, new Job());
        doThrow(ExecutionProbeException.of(ProbeReason.CREDENTIAL_INVALID, "已过期", "换票"))
                .when(clusters).requireCatalogAuthentication(cluster);
        var submitter = new Fabric8JobSubmitter(clusters);
        var request = new SubmissionRequest("id", "catalog", "callback", 1);
        assertThrows(ExecutionProbeException.class, () -> submitter.submit(request));
        assertDoesNotThrow(() -> submitter.submit(request));
        verify(lease, times(2)).close();
        verify(clusters, times(1)).requireCatalogAuthentication(cluster);
    }
}
