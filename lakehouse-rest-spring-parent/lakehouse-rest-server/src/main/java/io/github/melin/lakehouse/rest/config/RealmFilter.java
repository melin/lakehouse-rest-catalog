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

    RealmFilter(ObjectProvider<RealmContext> realm, ObjectProvider<RealmDirectory> directory, RealmSettings settings) {
        this.realm = realm;
        this.directory = directory;
        this.settings = settings;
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
            if (settings.getMode() == RealmSettings.Mode.CONTROL) {
                if (!request.getRequestURI().matches("/api/operations/v1/realms/[A-Z][A-Z0-9_]{0,62}")
                        || request.getHeader("Polaris-Realm") != null
                        || !exact(request, "Authorization", "Bearer " + settings.getOperatorToken())) {
                    response.setStatus(403);
                    return;
                }
                chain.doFilter(request, response);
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
                chain.doFilter(request, response);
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
}
