// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.domain.repo;

import io.github.melin.lakehouse.rest.domain.entity.ScanReceiptEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ScanReceiptRepository extends JpaRepository<ScanReceiptEntity, String> {
}
