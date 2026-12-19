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
@Table(name = "lakehouse_oidc_settings")
@Getter
@Setter
public class OidcSettingsEntity {
    @Id
    private Integer id = 1;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "login_scope", length = 512)
    private String loginScope;

    @Version
    private Long revision;
}
