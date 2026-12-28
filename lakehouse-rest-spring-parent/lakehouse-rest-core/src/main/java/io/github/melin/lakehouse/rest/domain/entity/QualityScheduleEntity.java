// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name = "lakehouse_quality_schedule", comment = "按稳定表标识配置的质量巡检计划")
public class QualityScheduleEntity {
    @Id
    @Column(length = 64, comment = "表稳定标识")
    private String tableId;
    @Column(nullable = false, comment = "目录前缀")
    private String catalog;
    @Column(nullable = false, comment = "执行主体")
    private String principal;
    @Column(nullable = false, comment = "调度间隔分钟数")
    private int intervalMinutes;
    @Column(nullable = false, comment = "是否启用")
    private boolean enabled;
    @Column(nullable = false, length = 36, comment = "编辑令牌")
    private String etag;
    @Version
    @Column(nullable = false, comment = "乐观锁版本")
    private Long revision;
}
