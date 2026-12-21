package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.service.BusinessMetricService;
import io.github.melin.lakehouse.rest.service.BusinessSemanticService;
import io.github.melin.lakehouse.rest.service.BusinessSemanticService.*;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/management/v1/business-domains")
@RequiredArgsConstructor
public class BusinessDomainController {
    private final BusinessSemanticService service;
    private final Clock clock;
    private final BusinessMetricService metrics;

    @PostMapping("/{id}/metrics/{key}/versions/{number}/execute")
    public BusinessMetricService.Result execute(
            @PathVariable String id, @PathVariable String key, @PathVariable int number) {
        return metrics.execute(id,key,number);
    }

    public record Create(String id, String owner) {}

    @GetMapping
    public List<Domain> list() { return service.list(); }

    @PostMapping
    public Domain create(@RequestBody Create request) { return service.create(request.id(), request.owner()); }

    @GetMapping("/{id}/assets")
    public List<Asset> assets(@PathVariable String id, @RequestParam String prefix) {
        return service.assets(id, prefix);
    }

    @GetMapping("/{id}")
    public Board board(@PathVariable String id, @RequestParam(defaultValue="false") boolean history,
                       @RequestParam(required=false) Long at, @RequestParam(required=false) String query,
                       @RequestParam(required=false) String tableId) {
        long now = clock.millis();
        return service.board(id, history, at == null ? now : Math.min(at, now), query, tableId);
    }

    @PostMapping("/{id}")
    public Domain change(@PathVariable String id, @RequestBody Command command) {
        return service.change(id, command);
    }
}
