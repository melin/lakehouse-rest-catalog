package io.github.melin.lakehouse.rest.domain.repo;

import io.github.melin.lakehouse.rest.domain.entity.BusinessSourceEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BusinessSourceRepository extends JpaRepository<BusinessSourceEntity, String> {}
