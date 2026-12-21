package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Getter
@Setter
@Table(name="lakehouse_business_source_event", comment="来源访问审计",
        indexes=@Index(name="idx_source_event", columnList="source_id,id"))
public class BusinessSourceEventEntity {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY)
    @Column(comment="事件编号")
    private Long id;
    @Column(name="source_id", length=129, nullable=false, comment="来源")
    private String sourceId;
    @Column(length=255, nullable=false, comment="操作者")
    private String actor;
    @Column(length=40, nullable=false, comment="操作或失败类别")
    private String action;
    @Column(name="checked_at", nullable=false, comment="检查时间")
    private long checkedAt;
    @Column(comment="操作代次")
    private Long generation;
}
