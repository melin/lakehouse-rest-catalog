// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.domain.entity.PrincipalEntity;
import io.github.melin.lakehouse.rest.domain.entity.PrincipalRoleEntity;
import io.github.melin.lakehouse.rest.dto.ManagementDtos.Principal;
import io.github.melin.lakehouse.rest.dto.ManagementDtos.PrincipalRole;
import java.util.LinkedHashMap;

/**
 * 管理实体 → 管理规格 DTO 的映射。
 *
 * <p>抽成静态工具而非放在各服务里，是为了打断
 * {@link PrincipalService} 与 {@link PrincipalRoleService} 之间的构造器依赖环：
 * 两者都需要把「另一方」的实体转成 DTO，若把映射放在服务上就会互相注入。
 */
public final class ManagementMappers {

    private ManagementMappers() {
    }

    /** 实体 → 规格 {@code Principal}。不含任何密钥字段。 */
    public static Principal toDto(PrincipalEntity entity) {
        return new Principal(
                entity.getName(),
                entity.getClientId(),
                new LinkedHashMap<>(entity.getProperties()),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getEntityVersion(),
                // 来源三项按枚举名回（`LOCAL` / `OIDC`），与库里那一列、事件里的属性同一个词表
                entity.getSource() == null ? null : entity.getSource().name(),
                entity.getExternalId(),
                entity.getDisplayName(),
                entity.getEmail(),
                entity.getLastLoginAt(), entity.isDisabled());
    }

    /** 实体 → 规格 {@code PrincipalRole}。 */
    public static PrincipalRole toDto(PrincipalRoleEntity entity) {
        return new PrincipalRole(
                entity.getName(),
                entity.isFederated(),
                new LinkedHashMap<>(entity.getProperties()),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getEntityVersion());
    }
}
