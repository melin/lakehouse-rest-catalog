// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.domain.repo;

import io.github.melin.lakehouse.rest.domain.entity.QualityRuleVersionEntity;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface QualityRuleVersionRepository extends JpaRepository<QualityRuleVersionEntity, Long> {
    Optional<QualityRuleVersionEntity> findFirstByRuleIdOrderByRuleVersionDesc(String ruleId);

    @Query("select r from QualityRuleVersionEntity r where r.tableId = :tableId and r.ruleVersion = "
            + "(select max(v.ruleVersion) from QualityRuleVersionEntity v where v.ruleId = r.ruleId) "
            + "order by r.ruleName")
    List<QualityRuleVersionEntity> findCurrentByTableId(String tableId);
}
