package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.domain.entity.BusinessSourceEventEntity;
import io.github.melin.lakehouse.rest.domain.repo.BusinessSourceEventRepository;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class BusinessSourceAudit {
    private final BusinessSourceEventRepository events;
    private final Clock clock;

    public record Event(String actor, String action, long checkedAt, Long generation) {}

    public List<Event> recent(String id) {
        return events.findTop30BySourceIdOrderByIdDesc(id).stream()
                .map(e -> new Event(e.getActor(),e.getAction(),e.getCheckedAt(),e.getGeneration())).toList();
    }

    // 失败的同步会回滚，诊断只保留稳定错误类别，不能携带原文或异常正文。
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failed(String id, String code) {
        record(id, code, null);
    }

    @Transactional
    public void record(String id, String action, Long generation) {
        var event = new BusinessSourceEventEntity();
        event.setSourceId(id);
        event.setActor(BusinessSemanticService.user());
        event.setAction(action);
        event.setGeneration(generation);
        event.setCheckedAt(clock.millis());
        events.save(event);
    }
}
