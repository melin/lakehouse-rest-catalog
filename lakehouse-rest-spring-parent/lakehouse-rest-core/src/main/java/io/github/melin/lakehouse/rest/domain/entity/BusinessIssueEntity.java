package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name="lakehouse_business_issue", comment="反馈工单",
        indexes=@Index(name="idx_issue_domain", columnList="domain_id"))
public class BusinessIssueEntity {
    @Id
    @Column(length=110,comment="记录标识")
    private String id;
    @Column(name="domain_id",nullable=false,length=64,comment="业务域")
    private String domainId;
    @Column(columnDefinition="text",nullable=false,comment="事件内容")
    private String document;
    @Version
    @Column(nullable=false,comment="并发版本")
    private Long revision;
}
