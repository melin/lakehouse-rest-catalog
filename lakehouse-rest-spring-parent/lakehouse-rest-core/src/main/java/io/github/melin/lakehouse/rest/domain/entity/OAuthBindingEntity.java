// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name = "lakehouse_oauth_binding", comment = "OAuth 客户端上限、委托与幂等回执")
public class OAuthBindingEntity {
    @Id
    @Column(name = "binding_key", length = 64, nullable = false, comment = "域、类型与对象标识摘要")
    private String key;

    @Column(name = "payload_json", nullable = false, columnDefinition = "text", comment = "授权内容或回执，不含密钥")
    private String payload;

    @Version
    @Column(name = "lock_version", nullable = false, comment = "并发控制版本")
    private Long lockVersion;
}
