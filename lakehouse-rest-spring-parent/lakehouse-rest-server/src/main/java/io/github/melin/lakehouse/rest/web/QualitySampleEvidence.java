// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.web;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 仅保存失败规则数。副本切换、容量淘汰或重启后拒绝返回，禁止从原表补查。 */
@Component
@RequiredArgsConstructor
class QualitySampleEvidence {
    private record Entry(long expires, List<Integer> failures) {}
    private final Clock clock;
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();

    @Scheduled(fixedDelay = 60000)
    synchronized void purge() {
        entries.values().removeIf(e -> e.expires() <= clock.millis());
    }

    synchronized void save(String id, List<Integer> values) {
        if (entries.size() >= 100) entries.remove(entries.keySet().iterator().next());
        entries.put(id, new Entry(clock.millis() + 300000, List.copyOf(values)));
    }

    synchronized Optional<List<Integer>> read(String id) {
        purge();
        return Optional.ofNullable(entries.get(id)).map(Entry::failures);
    }
}
