package io.github.melin.lakehouse.rest.engine.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.Map;
import java.util.Objects;
import org.apache.hadoop.conf.Configuration;
import org.apache.hadoop.fs.FileSystem;

/** 连接器在初始化时反射构造 provider。后台分片线程通过 provider 实例取票，不依赖线程上下文。 */
final class RenewingKeys {
    interface Source {
        Map<String, String> renew() throws IOException;
    }

    record Ticket(String id, String secret, String token) {
        @Override public String toString() { return "Ticket[redacted]"; }
    }

    private static final ThreadLocal<RenewingKeys> OPENING = new ThreadLocal<>();
    private final Source source;
    private final String scheme;
    private final String regionKey;
    private final String region;
    private Ticket ticket;
    private long refreshAt;

    static String regionKey(String scheme) {
        return switch (scheme) {
            case "obs" -> "fs.obs.endpoint";
            case "cosn" -> "fs.cosn.bucket.region";
            default -> throw new IllegalArgumentException("Unsupported storage scheme");
        };
    }

    private RenewingKeys(String scheme, Configuration conf, long expires, Source source) {
        this.scheme = scheme;
        this.source = source;
        regionKey = regionKey(scheme);
        region = conf.get(regionKey);
        install(conf, expires);
    }

    private static String take(Configuration conf, String key) {
        String value = conf.getRaw(key);
        conf.unset(key);
        return Objects.requireNonNull(value, key);
    }

    private void install(Configuration conf, long expires) {
        ticket = scheme.equals("obs")
                ? new Ticket(take(conf, "fs.obs.access.key"), take(conf, "fs.obs.secret.key"),
                        take(conf, "fs.obs.session.token"))
                : new Ticket(take(conf, "fs.cosn.userinfo.secretId"), take(conf, "fs.cosn.userinfo.secretKey"),
                        take(conf, "fs.cosn.userinfo.sessionToken"));
        refreshAt = expires - Math.min(300_000L, Math.max(0, expires - System.currentTimeMillis()) / 3);
    }

    static RenewingKeys current() {
        return Objects.requireNonNull(OPENING.get(), "Missing storage session");
    }

    static FileSystem connect(URI path, Configuration conf, long expires, Source source,
                              CloudSession.Factory factory) throws IOException {
        String scheme = path.getScheme();
        var keys = new RenewingKeys(scheme, conf, expires, source);
        String pkg = RenewingKeys.class.getPackageName();
        if (scheme.equals("obs")) {
            conf.set("fs.obs.security.provider", pkg + ".ObsStreamCredentials");
        } else {
            conf.set("fs.cosn.credentials.provider", pkg + ".CosStreamCredentials");
        }
        OPENING.set(keys);
        try {
            return factory.create(path, conf);
        } finally {
            OPENING.remove();
        }
    }

    synchronized Ticket get() {
        if (System.currentTimeMillis() >= refreshAt) {
            try {
                var fresh = source.renew();
                var conf = CloudSession.configuration(scheme, fresh);
                if (!region.equals(conf.get(regionKey))) throw new IOException("Storage region changed");
                install(conf, CloudSession.expiry(fresh));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
        return ticket;
    }
}
