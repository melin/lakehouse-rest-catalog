// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name = "lakehouse_quality_rule_version", comment = "数据质量规则发布历史", uniqueConstraints = {
        @UniqueConstraint(name = "uk_dq_rule_version", columnNames = {"rule_id", "rule_version"}),
        @UniqueConstraint(name = "uk_dq_rule_name_version", columnNames = {"table_id", "rule_name", "rule_version"})
})
public class QualityRuleVersionEntity {
    @Column(name = "field_binding", columnDefinition = "text", comment = "发布时绑定的表与字段身份")
    private String fieldBinding;

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(comment = "版本行主键")
    private Long id;
    @Column(name = "rule_id", nullable = false, length = 36, comment = "逻辑规则标识")
    private String ruleId;
    @Column(name = "table_id", nullable = false, length = 64, comment = "受检表稳定标识")
    private String tableId;
    @Column(name = "rule_name", nullable = false, length = 128, comment = "规则名称")
    private String ruleName;
    @Column(name = "rule_version", nullable = false, comment = "发布版本")
    private int ruleVersion;
    @Column(name = "definition_json", nullable = false, columnDefinition = "text", comment = "不可变规则定义")
    private String definitionJson;
    @Column(nullable = false, length = 255, comment = "发布主体")
    private String principal;
    @Column(name = "published_at", nullable = false, comment = "发布时间戳")
    private long publishedAt;
}
