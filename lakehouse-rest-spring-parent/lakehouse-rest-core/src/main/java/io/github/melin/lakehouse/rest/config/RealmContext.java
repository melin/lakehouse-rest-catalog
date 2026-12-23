package io.github.melin.lakehouse.rest.config;

import java.util.UUID;

/** Stable identity of the single database-backed security domain, independent of tenant headers. */
public record RealmContext(UUID instanceId, long realmId, long realmRevision) {
    public static final String DEFAULT_KEY = "DEFAULT";

    public RealmContext {
        if (instanceId == null || realmId != 1 || realmRevision != 1) {
            throw new IllegalArgumentException("Only DEFAULT revision 1 is supported");
        }
    }
}
