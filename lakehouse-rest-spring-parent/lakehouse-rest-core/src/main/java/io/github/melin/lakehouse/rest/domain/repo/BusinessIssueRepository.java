package io.github.melin.lakehouse.rest.domain.repo;

import io.github.melin.lakehouse.rest.domain.entity.BusinessIssueEntity;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BusinessIssueRepository extends JpaRepository<BusinessIssueEntity,String> {
    List<BusinessIssueEntity> findByDomainId(String domainId);
}
