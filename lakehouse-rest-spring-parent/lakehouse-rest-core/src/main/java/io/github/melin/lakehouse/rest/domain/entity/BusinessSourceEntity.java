package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name = "lakehouse_business_source", comment = "业务知识来源")
public class BusinessSourceEntity {
    @Id
    @Column(length = 129, comment = "域与来源标识")
    private String id;
    @Column(nullable = false, columnDefinition = "text", comment = "当前代次、授权和提升证据")
    private String document;
}
