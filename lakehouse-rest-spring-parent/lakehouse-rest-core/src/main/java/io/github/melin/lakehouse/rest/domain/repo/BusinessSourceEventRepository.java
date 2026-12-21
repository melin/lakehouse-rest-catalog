package io.github.melin.lakehouse.rest.domain.repo;

import io.github.melin.lakehouse.rest.domain.entity.BusinessSourceEventEntity;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BusinessSourceEventRepository extends JpaRepository<BusinessSourceEventEntity, Long> {
    List<BusinessSourceEventEntity> findTop30BySourceIdOrderByIdDesc(String sourceId);
}
