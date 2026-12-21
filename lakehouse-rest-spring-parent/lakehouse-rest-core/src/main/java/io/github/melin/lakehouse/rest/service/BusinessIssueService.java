package io.github.melin.lakehouse.rest.service;

import static io.github.melin.lakehouse.rest.service.BusinessSemanticService.*;

import io.github.melin.lakehouse.rest.domain.entity.BusinessIssueEntity;
import io.github.melin.lakehouse.rest.domain.repo.BusinessIssueRepository;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class BusinessIssueService {
    private final BusinessSearchService search;
    private final BusinessSemanticService business;
    private final BusinessIssueRepository issues;
    private final Clock clock;

    public enum Step { OPEN, ASSIGN, LINK, VERIFY, CLOSE, REOPEN }
    public record Report(String requestId, Ref ref, String problem) {}
    public record Decision(Step step, String assignee, Integer revision, String reason) {}
    public record Entry(String actor, long at, Decision decision) {}
    public record Ticket(String id, String reporter, String application, Report report, List<Entry> history) {}

    private Ticket save(BusinessIssueEntity row, Ticket ticket) {
        String payload = Json.write(ticket);
        check(payload.getBytes(StandardCharsets.UTF_8).length <= 60000,"Ticket capacity exceeded");
        row.setDocument(payload);
        issues.save(row);
        return ticket;
    }

    @Transactional
    public String report(String domain, String application, Report report) {
        check(report != null && report.ref() != null && report.problem() != null
                && !report.problem().isBlank() && report.problem().length() <= 2000,"Invalid feedback");
        business.sourceAccess(domain,Right.FEEDBACK,true);
        search.verify(domain,report.requestId(),application,report.ref());
        String identity = Json.write(Arrays.asList(domain,user(),application,report.ref(),
                report.problem().strip().toLowerCase(Locale.ROOT)));
        String id = UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
        if (issues.existsById(id)) return id;
        var row = new BusinessIssueEntity();
        row.setId(id);
        row.setDomainId(domain);
        var opened = new Entry(user(),clock.millis(),new Decision(Step.OPEN,null,null,null));
        save(row,new Ticket(id,user(),application,report,List.of(opened)));
        return id;
    }

    public List<Ticket> list(String domain) {
        business.sourceAccess(domain,Right.MANAGE,false);
        return issues.findByDomainId(domain).stream().map(row -> Json.read(row.getDocument(),Ticket.class))
                .filter(t -> business.canReview(domain,t.report().ref())).toList();
    }

    @Transactional
    public Ticket decide(String domain, String id, Decision decision) {
        business.sourceAccess(domain,Right.MANAGE,true);
        var row = issues.findById(id).filter(r -> domain.equals(r.getDomainId()))
                .orElseThrow(() -> ApiException.forbidden("Unavailable"));
        var ticket = Json.read(row.getDocument(),Ticket.class);
        var ref = ticket.report().ref();
        if (!business.canReview(domain,ref)) throw ApiException.forbidden("Unavailable");
        var history = new ArrayList<>(ticket.history());
        var last = history.get(history.size()-1).decision();
        check(decision.step() != null && decision.reason() != null && !decision.reason().isBlank(),"Reason required");
        boolean valid = switch (decision.step()) {
            case OPEN -> false;
            case ASSIGN -> last.step()!=Step.CLOSE && decision.assignee()!=null && !decision.assignee().isBlank();
            case LINK -> last.step()==Step.ASSIGN && decision.revision()!=null && decision.revision()>ref.number()
                    && business.canReview(domain,new Ref(ref.key(),decision.revision()));
            case VERIFY -> last.step()==Step.LINK && Objects.equals(decision.revision(),last.revision())
                    && search.asset(domain,ref.key(),null).ref().number()==last.revision();
            case CLOSE -> last.step()==Step.VERIFY && search.asset(domain,ref.key(),null).ref().number()==last.revision();
            case REOPEN -> last.step()==Step.CLOSE;
        };
        check(valid,"Invalid issue transition");
        history.add(new Entry(user(),clock.millis(),decision));
        return save(row,new Ticket(id,ticket.reporter(),ticket.application(),ticket.report(),history));
    }
}
