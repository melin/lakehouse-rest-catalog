// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

/** 在真实容器中核对 UI jar 的静态入口和控制台，避免只验证动态路由。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "springdoc.api-docs.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:api-doc-disabled;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
@ActiveProfiles("test")
class ApiDocDisabledTests {

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void disablingApiDocsAlsoClosesTheStaticEntry() throws Exception {
        for (String path : new String[]{"/doc.html", "/v3/api-docs", "/v3/api-docs/paimon",
                "/v3/api-docs/management", "/v3/api-docs/iceberg", "/swagger-ui.html",
                "/swagger-ui/index.html", "/knife4j-config"}) {
            assertEquals(404, get(path).statusCode(), path);
        }
    }

    @Test
    void consoleStillLoads() throws Exception {
        HttpResponse<String> console = get("/console/");
        assertEquals(200, console.statusCode());
        assertTrue(console.body().contains("id=\"app\""));
    }
}
