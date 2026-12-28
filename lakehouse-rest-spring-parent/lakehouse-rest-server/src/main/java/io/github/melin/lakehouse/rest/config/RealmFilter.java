// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Before MVC authentication, including OAuth, console, jobs and all three protocol surfaces. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
final class RealmFilter extends OncePerRequestFilter {
    private final ObjectProvider<RealmContext> realm;

    private final ObjectProvider<RealmDirectory> directory;
    private final RealmSettings settings;
    private final ObjectProvider<RealmTasks> tasks;

    RealmFilter(ObjectProvider<RealmContext> realm, ObjectProvider<RealmDirectory> directory, RealmSettings settings,
                ObjectProvider<RealmTasks> tasks) {
        this.realm = realm;
        this.directory = directory;
        this.settings = settings;
        this.tasks = tasks;
    }

    private static boolean exact(HttpServletRequest request, String name, String expected) {
        var values = request.getHeaders(name);
        return values.hasMoreElements() && MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), values.nextElement().getBytes(StandardCharsets.UTF_8))
                && !values.hasMoreElements();
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            String path = request.getRequestURI();
            if (settings.getMode() == RealmSettings.Mode.CONTROL) {
                response.setHeader("Cache-Control", "no-store");
                boolean read = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
                if (request.getHeader("Polaris-Realm") != null || request.getHeader("X-Realm-Gateway") != null) {
                    response.setStatus(403);
                    return;
                }
                if (read && (path.equals("/console") || path.equals("/console/"))) {
                    response.sendRedirect("/console/realm/index.html");
                    return;
                }
                // 仅公开独立运维入口和构建资源，不能让 SPA 路由回退绕过运维接口认证。
                if (read && (path.equals("/console/realm/index.html")
                        || path.matches("/console/realm/assets/[a-zA-Z0-9_-]+[.](js|css)"))) {
                    response.setHeader("Content-Security-Policy", "default-src 'self'; script-src 'self'; "
                            + "style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; "
                            + "base-uri 'none'; form-action 'none'; object-src 'none'");
                    response.setHeader("Referrer-Policy", "no-referrer");
                    chain.doFilter(request, response);
                    return;
                }
                if (!((read || "POST".equals(request.getMethod())) && path.equals("/api/operations/v1/realms")
                        || path.matches("/api/operations/v1/realms/[A-Z][A-Z0-9_]{0,62}"))
                        || !exact(request, "Authorization", "Bearer " + settings.getOperatorToken())) {
                    response.setStatus(403);
                    return;
                }
                chain.doFilter(request, response);
                return;
            }
            if (path.startsWith("/console/realm/")) {
                response.setStatus(404);
                return;
            }
            if (settings.getMode() == RealmSettings.Mode.MEMBER) {
                if (request.getHeader("Forwarded") != null
                        || !exact(request, "X-Forwarded-Host", settings.getGatewayHost())
                        || !exact(request, "X-Forwarded-Proto", "https")
                        || !exact(request, "Polaris-Realm", settings.getKey())
                        || !exact(request, "X-Realm-Gateway", settings.getGatewaySecret())) {
                    response.setStatus(403);
                    return;
                }
                try {
                    RealmContext active = directory.getObject().resolve(true);
                    if (!active.instanceId().equals(realm.getObject().instanceId())
                            || active.realmId() != realm.getObject().realmId()) {
                        response.setStatus(403);
                        return;
                    }
                    RequestContext.bindRealm(active);
                } catch (io.github.melin.lakehouse.rest.support.ApiException denied) {
                    response.setStatus(403);
                    return;
                } catch (org.springframework.dao.DataAccessException unavailable) {
                    response.setStatus(503);
                    return;
                }
                audit(request, response, chain);
                return;
            }
            // 网关错投到独立服务时也不允许降级至 DEFAULT。
            if (request.getHeader("X-Realm-Gateway") != null) {
                response.setStatus(400);
                return;
            }
            var headers = request.getHeaders("Polaris-Realm");
            if (headers.hasMoreElements()
                    && (!RealmContext.DEFAULT_KEY.equals(headers.nextElement()) || headers.hasMoreElements())) {
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                return;
            }
            RequestContext.bindRealm(realm.getObject());
            chain.doFilter(request, response);
        } finally {
            RequestContext.clear();
        }
    }

    private void audit(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        var current = RequestContext.realm();
        String trace = java.util.UUID.randomUUID().toString();
        RequestContext.setRequestId(trace);
        response.setHeader("X-Realm-Trace", trace);
        int status = 500;
        try {
            chain.doFilter(request, response);
            status = response.getStatus();
        } finally {
            // 拦截器已清理线程身份。只取认证成功时保存的主体，绝不持久化原始路径、头或载荷。
            var actor = request.getAttribute("lakehouse.verifiedActor");
            try {
                String operation = operation(request);
                String identity = actor instanceof String name ? name : "anonymous";
                if (actor == null && status < 400 && (operation.equals("CALLBACK") || operation.equals("SUBMISSION"))) {
                    identity = request.getRequestURI().contains("/optimization/jobs/")
                            ? "system:optimizer" : "system:sensitivity-scanner";
                }
                tasks.getObject().record(current, trace, identity, operation, status);
            } catch (RuntimeException unavailable) {
                logger.error("Realm audit unavailable for trace " + trace);
            }
        }
    }

    private static String operation(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path.endsWith("/revoke") || ("DELETE".equals(request.getMethod())
                && (path.contains("/principal-roles/") || path.contains("/delegations/")))) return "REVOKE";
        if (path.contains("/delegations") || path.contains("/principal-roles")
                || path.contains("/client-policy")) return "AUTHORIZATION";
        if (path.endsWith("/result") || ("POST".equals(request.getMethod()) && path.contains("/items"))) return "CALLBACK";
        if (path.endsWith("/submission")) return "SUBMISSION";
        if (path.contains("/quality/runs")) return "QUALITY";
        if (path.contains("/sensitivity-scans")) return "SCAN";
        if (path.contains("/optimization/")) return "OPTIMIZE";
        if (path.endsWith("/login") || path.endsWith("/tokens")) return "LOGIN";
        return "REQUEST";
    }
}
