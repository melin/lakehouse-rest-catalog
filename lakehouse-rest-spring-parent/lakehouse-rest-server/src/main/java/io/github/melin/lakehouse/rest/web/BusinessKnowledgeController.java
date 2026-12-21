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

    @ModelAttribute
    public void preventCaching(jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control","private, no-store");
    }

    @GetMapping("/status")
    public Status status(@PathVariable String id, @PathVariable String source) {
        return knowledge.status(id,source);
    }

    @PutMapping("/permissions/{reader}")
    public void permit(@PathVariable String id, @PathVariable String source, @PathVariable String reader,
                       @RequestBody Permit permit) {
        knowledge.permit(id,source,reader,permit);
    }

    @PostMapping("/inspect/{operation}")
    public Inspection inspect(@PathVariable String id, @PathVariable String source, @PathVariable Operation operation) {
        return knowledge.inspect(id,source,operation);
    }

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
