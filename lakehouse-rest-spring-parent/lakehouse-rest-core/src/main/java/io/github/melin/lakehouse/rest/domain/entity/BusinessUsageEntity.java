package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name="lakehouse_business_usage", comment="检索和回答事件",
        indexes=@Index(name="idx_usage_domain", columnList="domain_id"))
public class BusinessUsageEntity {
    @Id
    @Column(length=110,comment="记录标识")
    private String id;
    @Column(name="domain_id",nullable=false,length=64,comment="业务域")
    private String domainId;
    @Column(name="request_id",nullable=false,length=36,comment="业务请求")
    private String requestId;
    @Column(columnDefinition="text",nullable=false,comment="事件内容")
    private String document;
    @Version
    @Column(nullable=false,comment="并发版本")
    private Long revision;
}
