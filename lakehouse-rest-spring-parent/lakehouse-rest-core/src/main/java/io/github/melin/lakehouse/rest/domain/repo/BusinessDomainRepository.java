package io.github.melin.lakehouse.rest.domain.repo;

import io.github.melin.lakehouse.rest.domain.entity.BusinessDomainEntity;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface BusinessDomainRepository extends JpaRepository<BusinessDomainEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<BusinessDomainEntity> findLockedById(String id);
}
