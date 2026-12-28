// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 只保存回执摘要，避免再次落库扫描样本。 */
@Entity
@Table(name = "lakehouse_scan_receipt", comment = "扫描回执摘要")
@Getter
@NoArgsConstructor
public class ScanReceiptEntity {
    @Id
    @Column(length = 64, comment = "回执主键")
    private String id;

    @Column(name = "scan_id", comment = "所属扫描", length = 64, nullable = false)
    private String scanId;

    @Column(length = 64, nullable = false, comment = "回执内容摘要")
    private String digest;

    public ScanReceiptEntity(String id, String scanId, String digest) {
        this.id = id;
        this.scanId = scanId;
        this.digest = digest;
    }
}
