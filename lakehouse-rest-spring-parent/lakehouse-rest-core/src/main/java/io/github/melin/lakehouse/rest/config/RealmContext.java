// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.config;

import java.util.UUID;

/** 单域沿用本库标识，托管域由注册库分配实例、域 ID 和修订。 */
public record RealmContext(UUID instanceId, long realmId, long realmRevision, String realmKey) {
    public static final String DEFAULT_KEY = "DEFAULT";

    public RealmContext(UUID instanceId, long realmId, long realmRevision) {
        this(instanceId, realmId, realmRevision, DEFAULT_KEY);
    }

    public RealmContext {
        if (instanceId == null || realmKey == null || realmId < 1 || realmRevision < 1
                || (DEFAULT_KEY.equals(realmKey) && (realmId != 1 || realmRevision != 1))
                || (!DEFAULT_KEY.equals(realmKey) && (realmId < 2 || !realmKey.matches("[A-Z][A-Z0-9_]{0,62}")))) {
            throw new IllegalArgumentException("Invalid realm identity");
        }
    }

    public boolean managed() {
        return !DEFAULT_KEY.equals(realmKey);
    }

    public String namespace() {
        return instanceId + "/" + realmId + "/" + realmRevision;
    }
}
