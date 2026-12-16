package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.service.SchedulerLease;
import io.github.melin.lakehouse.rest.support.DatabaseClock;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 只有部署管理员能配置巡检目标与执行主体。每次触发仍经过申请接口的实时授权。 */
@Component
@EnableScheduling
@ConditionalOnProperty(prefix = "lakehouse.rest.quality", name = "scheduler-enabled", havingValue = "true")
@RequiredArgsConstructor
@EnableConfigurationProperties(QualityProfileScheduler.Settings.class)
public class QualityProfileScheduler {
    private static final Logger log = LoggerFactory.getLogger(QualityProfileScheduler.class);
    private final Settings settings;
    private final SchedulerLease leases;
    private final DatabaseClock clock;
    private final QualityRunController runs;
    // 仅减少已确认的重复 HTTP 请求。跨副本的幂等依据是数据库中的运行 ID。
    private final java.util.Map<Job, String> confirmed = new java.util.concurrent.ConcurrentHashMap<>();

    @ConfigurationProperties("lakehouse.rest.quality")
    public record Settings(List<Job> schedules) {
        public Settings {
            schedules = schedules == null ? List.of() : List.copyOf(schedules);
        }
    }

    public record Job(String catalog, String tableId, String principal, int intervalMinutes) {
        public Job {
            if (intervalMinutes < 1 || intervalMinutes > 525600 || catalog == null || catalog.isBlank()
                    || tableId == null || tableId.isBlank() || principal == null || principal.isBlank()) {
                throw new IllegalArgumentException("Invalid quality schedule");
            }
        }

        String runId(long now) {
            long slot = now / (intervalMinutes * 60000L);
            String key = "quality:" + tableId + ":" + intervalMinutes + ":" + slot;
            return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
        }
    }

    @Scheduled(fixedDelay = 30000, initialDelay = 30000)
    public void tick() {
        if (settings.schedules().isEmpty()) return;
        try (var lease = leases.acquire(SchedulerLease.CHANNEL_QUALITY)) {
            if (!lease.held()) return;
            long now = clock.nowMillis();
            for (Job job : settings.schedules()) {
                if (lease.lost()) return;
                try {
                    RequestContext.setPrincipal(job.principal());
                    String id = job.runId(now);
                    if (!id.equals(confirmed.get(job)) && runs.schedule(job.catalog(), job.tableId(), id)) {
                        confirmed.put(job, id);
                    }
                } catch (RuntimeException failure) {
                    log.warn("Quality schedule failed for table {} ({})", job.tableId(),
                            failure.getClass().getSimpleName());
                } finally {
                    RequestContext.clear();
                }
            }
        }
    }
}
