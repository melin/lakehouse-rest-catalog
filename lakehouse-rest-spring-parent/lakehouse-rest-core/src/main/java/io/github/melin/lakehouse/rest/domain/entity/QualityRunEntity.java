// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.Length;
import org.springframework.data.domain.Persistable;

@Entity
@Getter
@Setter
@Table(name = "lakehouse_quality_run", comment = "数据质量运行与结果")
public class QualityRunEntity implements Persistable<String> {
    // 运行 ID 由客户端分配。并发申请只能插入，不能用 merge 覆盖已存在的快照。
    @Transient
    private boolean newRecord = true;

    @Override
    public boolean isNew() {
        return newRecord;
    }

    @PostLoad
    @PostPersist
    private void markPersisted() {
        newRecord = false;
    }

    @Id
    @Column(length = 36, comment = "运行标识")
    private String id;
    @Column(nullable = false, length = 64, comment = "目录稳定标识")
    private String catalogId;
    @Column(nullable = false, length = 64, comment = "目标表稳定标识")
    private String tableId;
    @Column(nullable = false, length = 255, comment = "申请主体")
    private String principal;
    @Column(nullable = false, length = 64, comment = "申请内容摘要")
    private String requestDigest;
    @Column(nullable = false, length = 64, comment = "单次回写密钥摘要")
    private String callbackDigest;
    @Column(nullable = false, comment = "固定评估时间戳")
    private long evaluatedAt;
    @Column(nullable = false, length = 255, comment = "固定输入版本或批次")
    private String inputRef;
    @Column(nullable = false, length = Length.LONG32, comment = "规则快照")
    private String snapshotJson;
    @Column(length = Length.LONG32, comment = "最终执行与提交结果")
    private String resultJson;
}
