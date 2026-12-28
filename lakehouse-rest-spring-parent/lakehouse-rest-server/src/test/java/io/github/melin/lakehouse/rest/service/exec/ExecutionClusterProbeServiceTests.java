// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.service.exec;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExecutionClusterProbeServiceTests {

    @Test
    void admissionDoesNotInferRepositoryVisibilityOrSuccessfulPull() {
        String image = "registry.cn-hangzhou.aliyuncs.com/example/optimizer:release";
        var anonymous = ExecutionClusterProbeService.admissionResult("test", image, List.of());
        assertEquals("WARN", anonymous.status());
        assertFalse(anonymous.summary().contains("是私有仓库"));
        assertTrue(anonymous.fix().contains("公开镜像无需配置凭据"));

        var configured = ExecutionClusterProbeService.admissionResult("test", image, List.of("pull"));
        assertEquals("PASS", configured.status());
        assertTrue(configured.summary().contains("尚未验证"));
    }
}
