package io.github.melin.lakehouse.rest.domain.repo;

import io.github.melin.lakehouse.rest.domain.entity.BusinessUsageEntity;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BusinessUsageRepository extends JpaRepository<BusinessUsageEntity,String> {
    List<BusinessUsageEntity> findByDomainId(String domainId);
}
