// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.QualityScheduleEntity;
import io.github.melin.lakehouse.rest.domain.repo.QualityScheduleRepository;
import io.github.melin.lakehouse.rest.support.ApiException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class QualityScheduleService {
    private final QualityScheduleRepository schedules;

    public List<QualityScheduleEntity> active() {
        return schedules.findActive();
    }

    public QualityScheduleEntity get(String tableId) {
        return schedules.findById(tableId).orElse(null);
    }

    @Transactional
    public void change(String catalog, String tableId, String etag, Integer minutes, Boolean enabled, boolean remove) {
        var row = get(tableId);
        // 随机令牌也覆盖删除后重建的情况，事务内再由乐观锁保护。
        if (!Objects.equals(etag, row == null ? null : row.getEtag()) || (remove && row == null)) {
            throw conflict();
        }
        try {
            if (remove) {
                schedules.delete(row);
                schedules.flush();
                return;
            }
            if (minutes == null || minutes < 1 || minutes > 525600 || enabled == null) {
                throw ApiException.badRequest("Expected enabled and an interval of 1 to 525600 minutes");
            }
            if (row == null) row = new QualityScheduleEntity();
            row.setTableId(tableId);
            row.setCatalog(catalog);
            row.setPrincipal(RequestContext.principal());
            row.setIntervalMinutes(minutes);
            row.setEnabled(enabled);
            row.setEtag(UUID.randomUUID().toString());
            schedules.saveAndFlush(row);
        } catch (DataIntegrityViolationException | OptimisticLockingFailureException concurrent) {
            throw conflict();
        }
    }

    private ApiException conflict() {
        return ApiException.conflict("Quality schedule changed. Refresh and retry");
    }
}
