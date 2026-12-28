// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.domain.repo;

import io.github.melin.lakehouse.rest.domain.entity.QualityScheduleEntity;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface QualityScheduleRepository extends JpaRepository<QualityScheduleEntity, String> {
    // 删除或注销的表不再进入轮询，同名新表有独立 ID。
    @Query("select s from QualityScheduleEntity s where s.enabled = true "
            + "and exists (select t.id from TableEntity t where t.id = s.tableId)")
    List<QualityScheduleEntity> findActive();
}
