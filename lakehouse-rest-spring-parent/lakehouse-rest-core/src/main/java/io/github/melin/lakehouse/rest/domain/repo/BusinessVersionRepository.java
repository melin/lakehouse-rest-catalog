package io.github.melin.lakehouse.rest.domain.repo;

import io.github.melin.lakehouse.rest.domain.entity.BusinessVersionEntity;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BusinessVersionRepository extends JpaRepository<BusinessVersionEntity, Long> {
    List<BusinessVersionEntity> findByDomainIdAndDomainRevisionLessThanEqualOrderByDomainRevisionAscIdAsc(
            String domainId, long revision);
}
