package io.github.melin.lakehouse.rest.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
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

    RealmFilter(ObjectProvider<RealmContext> realm) {
        this.realm = realm;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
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
