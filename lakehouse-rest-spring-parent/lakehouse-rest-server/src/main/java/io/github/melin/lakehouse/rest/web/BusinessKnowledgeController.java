package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.service.BusinessKnowledgeService;
import io.github.melin.lakehouse.rest.service.BusinessKnowledgeService.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/management/v1/business-domains/{id}/sources/{source}")
public class BusinessKnowledgeController {
    private final BusinessKnowledgeService knowledge;

    @PutMapping
    public long sync(@PathVariable String id, @PathVariable String source, @RequestBody Sync request) {
        return knowledge.sync(id, source, request);
    }

    @GetMapping
    public View read(@PathVariable String id, @PathVariable String source) {
        return knowledge.read(id, source);
    }

    @PostMapping("/promotions")
    public Evidence promote(@PathVariable String id, @PathVariable String source, @RequestBody Promote request) {
        return knowledge.promote(id, source, request);
    }
}
