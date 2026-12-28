// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.CheckConstraint;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** V22 owns the singleton. There is deliberately no write repository in single-realm mode. */
@Entity
@Immutable
@Table(name = "lakehouse_realm", comment = "实例默认安全域，由迁移初始化",
        check = @CheckConstraint(constraint = "realm_id = 1"))
public class RealmEntity {
    @Id
    @Column(name = "realm_id", nullable = false, comment = "实例内固定域 ID")
    private Long id;

    @Column(name = "instance_id", nullable = false, length = 36, comment = "各副本共用的实例 UUID")
    private String instanceId;

    @Column(name = "realm_key", nullable = false, unique = true, length = 64, comment = "域路由键")
    private String realmKey;

    @Column(name = "realm_revision", nullable = false, comment = "域修订")
    private long realmRevision;

    @Column(name = "state_value", nullable = false, length = 16, comment = "域状态")
    private String state;
}
