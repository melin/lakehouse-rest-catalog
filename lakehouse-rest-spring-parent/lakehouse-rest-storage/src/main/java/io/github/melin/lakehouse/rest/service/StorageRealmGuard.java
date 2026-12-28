package io.github.melin.lakehouse.rest.service;

/** 服务端在取票前和返回前核对当前域，避免切换修订时沿用旧请求的凭据。 */
@FunctionalInterface
public interface StorageRealmGuard {
    void requireActiveRealm();
}
