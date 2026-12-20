package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name = "lakehouse_business_domain", comment = "业务域和定义版本")
public class BusinessDomainEntity {
    @Id
    @Column(length = 64, comment = "稳定域标识")
    private String id;
    @Column(nullable = false, length = 255, comment = "负责人")
    private String owner;
    @Version
    @Column(nullable = false, comment = "并发修订号")
    private Long revision;
    @Column(nullable = false, columnDefinition = "text", comment = "授权与定义版本快照")
    private String document;
}
