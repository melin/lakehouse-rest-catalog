// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.config;

import io.github.melin.lakehouse.rest.support.ApiException;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** No caller-supplied JDBC URL/options. Only targets approved by the CONTROL operator are reachable. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "lakehouse.realm.mode", havingValue = "CONTROL")
public class MemberDatabase {
    private static final Pattern HOST = Pattern.compile(
            "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:[.][a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*");
    private static final Set<String> RESERVED = Set.of("postgres", "template0", "template1",
            "mysql", "sys", "information_schema", "performance_schema");
    private final RealmSettings settings;
    private final Semaphore slots = new Semaphore(2);

    public record Request(String action, String engine, String host, int port, String database,
                          String username, String password, String admin, String adminPassword,
                          String legacy, String confirmation) {
        @Override public String toString() { return "MemberDatabase.Request[redacted]"; }
    }

    public record Result(String status, String storeId) {}

    private static boolean credential(String value) {
        return value != null && !value.isBlank() && value.length() <= 1024;
    }

    private static ApiException fail(int status, String message) {
        return new ApiException(status, null, null, message);
    }

    String url(Request r) {
        boolean mysql = "mysql".equals(r.engine());
        if ((!mysql && !"postgresql".equals(r.engine())) || r.host() == null || r.host().length() > 253
                || !HOST.matcher(r.host()).matches() || r.port() < 1 || r.port() > 65535
                || r.database() == null || !r.database().matches("[a-zA-Z0-9_]{1,63}")
                || RESERVED.contains(r.database().toLowerCase(java.util.Locale.ROOT))) {
            throw ApiException.badRequest("Invalid MEMBER target");
        }
        String target = r.engine() + "://" + r.host() + ":" + r.port() + "/" + r.database();
        if (!settings.getMemberTargets().contains(target)) {
            throw fail(422, "Unapproved MEMBER target");
        }
        // The loopback exception is for local port forwarding and isolated tests only.
        boolean local = "127.0.0.1".equals(r.host());
        String options = mysql
                ? "?connectTimeout=5000&socketTimeout=45000&allowLoadLocalInfile=false&sslMode="
                    + (local ? "DISABLED&allowPublicKeyRetrieval=true" : "VERIFY_IDENTITY")
                : "?connectTimeout=5&socketTimeout=45&sslmode=" + (local ? "disable" : "verify-full");
        return "jdbc:" + target + options;
    }

    public Result execute(Request r) {
        boolean test = "TEST".equals(r.action());
        if (!credential(r.username()) || !credential(r.password()) || (!test && (
                !"INITIALIZE".equals(r.action()) || !credential(r.admin()) || !credential(r.adminPassword())
                || r.legacy() == null || !r.legacy().matches("[A-Za-z0-9_]{1,63}")
                || r.legacy().equalsIgnoreCase(r.admin())
                || r.legacy().equalsIgnoreCase(r.username()) || r.admin().equalsIgnoreCase(r.username())
                || r.database() == null || !r.database().equals(r.confirmation())))) {
            throw ApiException.badRequest("Invalid MEMBER credentials or confirmation");
        }
        String url = url(r);
        if (!slots.tryAcquire()) throw fail(429, "MEMBER provisioning busy");
        try {
            String id = RealmStore.initialize("MEMBER", r.database(), r.legacy(), url, r.username(),
                    r.password(), r.admin(), r.adminPassword(), test);
            return new Result(id == null ? "EMPTY" : "READY", id);
        } catch (SQLException e) {
            throw fail(424, "MEMBER connection or SQL check failed");
        } catch (Exception e) {
            // Do not propagate driver/Flyway diagnostics, JDBC URLs or credentials.
            throw fail(409, "MEMBER store or migration guard rejected");
        } finally {
            slots.release();
        }
    }
}
