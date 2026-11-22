package io.github.melin.lakehouse.rest.domain.repo;

import io.github.melin.lakehouse.rest.domain.entity.QualityRunEntity;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface QualityRunRepository extends JpaRepository<QualityRunEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select run from QualityRunEntity run where run.id = :id")
    Optional<QualityRunEntity> lockById(String id);
}
