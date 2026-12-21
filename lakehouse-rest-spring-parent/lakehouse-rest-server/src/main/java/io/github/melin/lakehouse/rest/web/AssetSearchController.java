package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.service.AssetSearchService;
import io.github.melin.lakehouse.rest.service.AssetSearchStats;
import io.github.melin.lakehouse.rest.service.AuthorizationService;
import io.github.melin.lakehouse.rest.service.CatalogMetrics;
import java.util.Optional;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/management/v1/asset-search")
@RequiredArgsConstructor
public class AssetSearchController {
    private final Optional<CatalogMetrics> metrics;
    private final AssetSearchService search;
    private final AssetSearchStats stats;
    private final AuthorizationService authorization;

    public record Page(List<AssetSearchService.Hit> hits, int total, String ticket, AssetSearchStats.Summary stats) {}
    public record Click(String ticket) {}

    @PostMapping("/query")
    public Page query(@RequestBody AssetSearchService.Query query,
                      @RequestParam(value = "ticket", required = false) String previous) {
        long started = System.nanoTime();
        AssetSearchService.Result result;
        try {
            result = search.search(query);
        } catch (RuntimeException failure) {
            metrics.ifPresent(m -> m.search(query, "error", started));
            throw failure;
        }
        metrics.ifPresent(m -> m.search(query, result.total() == 0 ? "miss" : "hit", started));
        String actor = RequestContext.principal();
        String ticket = stats.record(actor, query, result.total(), previous);
        return new Page(result.hits(), result.total(), ticket,
                authorization.isServiceAdmin(actor) ? stats.summary() : null);
    }

    @PostMapping("/click")
    public void click(@RequestBody Click click) {
        stats.click(RequestContext.principal(), click.ticket());
    }
}
