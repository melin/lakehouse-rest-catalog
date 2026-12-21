package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.service.BusinessSemanticService.Ref;
import io.github.melin.lakehouse.rest.service.BusinessIssueService;
import io.github.melin.lakehouse.rest.service.BusinessIssueService.*;
import io.github.melin.lakehouse.rest.service.BusinessSearchService;
import io.github.melin.lakehouse.rest.service.BusinessSearchService.*;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/management/v1/business-domains")
public class BusinessFeedbackController {
    private final BusinessSearchService search;
    private final BusinessIssueService issues;

    @PostMapping("/analytics/search")
    public Page search(@RequestBody Search query) { return search.search(query,null); }

    @PostMapping("/{domain}/answers/{request}")
    public void answer(@PathVariable String domain, @PathVariable String request, @RequestBody Answer answer) {
        search.answer(domain,request,null,answer);
    }

    @PostMapping("/{domain}/issues")
    public String report(@PathVariable String domain, @RequestBody Report report) {
        return issues.report(domain,null,report);
    }

    @GetMapping("/{domain}/issues")
    public List<Ticket> tickets(@PathVariable String domain) { return issues.list(domain); }

    @PostMapping("/{domain}/issues/{id}")
    public Ticket change(@PathVariable String domain, @PathVariable String id, @RequestBody Decision decision) {
        return issues.decide(domain,id,decision);
    }

    public record Scope(List<String> domains, Ref ref) {}
    @PostMapping("/analytics/health")
    public Health health(@RequestBody Scope scope) { return search.health(scope.domains(),scope.ref()); }
}
