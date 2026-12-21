package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.support.Digests;
import io.github.melin.lakehouse.rest.support.Json;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 进程级统计。只在有结果时签发短期点击凭证，不存关键词和结果列表。 */
@Component
@RequiredArgsConstructor
public class AssetSearchStats {
    private static final long TTL = Duration.ofMinutes(15).toMillis();
    private static final int CAPACITY = 4096;
    private final Clock clock;
    private final LinkedHashMap<String, Ticket> tickets = new LinkedHashMap<>();
    private long searches;
    private long misses;
    private long clicks;

    private record Ticket(String actor, String fingerprint, long expires) {}
    public record Summary(long searches, long hits, long misses, long clicks) {}

    public synchronized Summary summary() {
        return new Summary(searches, searches - misses, misses, clicks);
    }

    public synchronized String record(String actor, AssetSearchService.Query query, int total, String previous) {
        long now = clock.millis();
        tickets.values().removeIf(t -> t.expires() <= now);
        String fingerprint = Digests.sha256Hex(Json.write(new Object[] {query.query(), query.kind(),
                query.catalog(), query.format(), query.domain(), query.owner()}));
        if (query.offset() > 0 || previous != null) {
            Ticket ticket = tickets.get(previous);
            return total > query.offset() && ticket != null && ticket.actor().equals(actor)
                    && ticket.fingerprint().equals(fingerprint) ? previous : null;
        }
        searches++;
        if (total == 0) {
            misses++;
            return null;
        }
        if (tickets.size() >= CAPACITY) tickets.remove(tickets.keySet().iterator().next());
        String id = UUID.randomUUID().toString();
        tickets.put(id, new Ticket(actor, fingerprint, now + TTL));
        return id;
    }

    public synchronized void click(String actor, String ticketId) {
        Ticket ticket = tickets.get(ticketId);
        if (ticket != null && ticket.actor().equals(actor) && ticket.expires() > clock.millis()) {
            tickets.remove(ticketId);
            clicks++;
        }
    }
}
