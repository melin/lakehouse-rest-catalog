// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/** 部署划定信任边界，在线设置只能收窄登录范围或暂停登录。 */
@Entity
@Table(name = "lakehouse_oidc_settings", comment = "OIDC 登录设置")
@Getter
@Setter
public class OidcSettingsEntity {
    @Id
    @Column(comment = "固定主键")
    private Integer id = 1;

    @Column(nullable = false, comment = "是否允许登录")
    private boolean enabled = true;

    @Column(name = "login_scope", length = 512, comment = "允许的登录范围")
    private String loginScope;

    @Version
    @Column(comment = "乐观锁版本")
    private Long revision;
}
