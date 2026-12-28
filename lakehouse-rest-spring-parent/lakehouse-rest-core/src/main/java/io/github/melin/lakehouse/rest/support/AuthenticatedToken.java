// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.support;

/**
 * 一个已验证令牌的身份。
 *
 * <p>三种令牌来源（静态令牌、控制台自签发的访问令牌、外部 OIDC 令牌）验证完
 * 统一携带主体、失效时刻和可选角色上界。受限票的允许项必须来自激活角色。
 *
 * <p>{@code expiresAtMillis} 允许为 {@code null}，表示令牌没有失效时刻。
 * 只有静态令牌是这种情况：它写在服务端配置里，生命周期由运维决定，
 * 服务端无从得知。用 {@code 0} 表示「不过期」会让「已过期」的判断多一个特例，
 * 所以用可空引用把这两种情况分开。
 */
public record AuthenticatedToken(String principal, Long expiresAtMillis, RoleScope scope) {
    public AuthenticatedToken(String principal, Long expiresAtMillis) {
        this(principal, expiresAtMillis, null);
    }

    public AuthenticatedToken {
        if (principal == null || principal.isBlank()) {
            throw new IllegalArgumentException("principal must not be blank");
        }
    }
}
