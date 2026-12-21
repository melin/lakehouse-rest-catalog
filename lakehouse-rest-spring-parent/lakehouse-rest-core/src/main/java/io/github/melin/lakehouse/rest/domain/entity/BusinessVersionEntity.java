package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name = "lakehouse_business_version", comment = "业务定义状态快照",
        uniqueConstraints = @UniqueConstraint(name = "uq_business_snapshot",
                columnNames = {"domain_id", "definition_key", "version_no", "domain_revision"}),
        indexes = @Index(name = "idx_business_revision", columnList = "domain_id,domain_revision,id"))
public class BusinessVersionEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(comment = "快照序号")
    private Long id;
    @Column(name = "domain_id", nullable = false, length = 64, comment = "所属业务域")
    private String domainId;
    @Column(name = "definition_key", nullable = false, length = 64, comment = "定义标识")
    private String definitionKey;
    @Column(name = "version_no", nullable = false, comment = "定义版本")
    private int versionNo;
    @Column(name = "domain_revision", nullable = false, comment = "提交时业务域修订号")
    private long domainRevision;
    @Column(nullable = false, columnDefinition = "text", comment = "版本与审批状态")
    private String payload;
}
