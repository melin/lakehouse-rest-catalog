// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** 只连接本机测试桶，AWS CLI 子进程只使用已下发的临时三件套。 */
public final class RealmMinioProbe {
    private RealmMinioProbe() {}

    public static String endpoint() {
        String endpoint = System.getenv("REALM_TEST_MINIO");
        assertNotNull(endpoint);
        assertTrue(endpoint.matches("http://127[.]0[.]0[.]1:[0-9]+"));
        return endpoint;
    }

    public static void check(Map<String, String> token, boolean allowed, String action, String key) throws Exception {
        var args = new ArrayList<>(List.of("aws", "--endpoint-url", endpoint(), "--region", "us-east-1",
                "s3api", action, "--bucket", "realm-probe",
                action.equals("list-objects-v2") ? "--prefix" : "--key", key));
        var command = new ProcessBuilder(args);
        command.environment().put("AWS_ACCESS_KEY_ID", token.get("s3.access-key-id"));
        command.environment().put("AWS_SECRET_ACCESS_KEY", token.get("s3.secret-access-key"));
        command.environment().put("AWS_SESSION_TOKEN", token.get("s3.session-token"));
        var process = command.redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS));
            if (allowed) {
                assertEquals(0, process.exitValue(), action);
            } else {
                assertNotEquals(0, process.exitValue(), action);
                String error = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(error.contains("403") || error.contains("AccessDenied"), action);
            }
        } finally {
            process.destroyForcibly();
        }
    }
}
