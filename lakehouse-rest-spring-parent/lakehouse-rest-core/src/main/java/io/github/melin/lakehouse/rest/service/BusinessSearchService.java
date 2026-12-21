package io.github.melin.lakehouse.rest.service;

import static io.github.melin.lakehouse.rest.service.BusinessSemanticService.*;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.BusinessUsageEntity;
import io.github.melin.lakehouse.rest.domain.repo.BusinessUsageRepository;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class BusinessSearchService {
    private final BusinessSemanticService business;
    private final BusinessUsageRepository usage;
    private final Clock clock;

    public record Hit(String domain, Ref ref, String name, String description, Source asset, String link) {}
    public record Page(String requestId, List<Hit> hits, int total) {}
    public record Search(List<String> domains, String query, int offset, int limit, String eventId) {}
    public enum Rating { POSITIVE, NEUTRAL, NEGATIVE }
    public record Answer(Set<Ref> citations, Rating rating) {}
    record Receipt(String actor, String application, long created, String signature, List<Ref> refs, Answer answer) {}

    // 管理 API 只有用户身份。MCP 额外以服务端已配置的应用主体独立检查同一对象。
    static <T> T app(String application, Supplier<T> call) {
        return application == null ? call.get() : RequestContext.asApplication(application,call);
    }

    public void access(String domain, String application, Right right) {
        business.sourceAccess(domain,right,false);
        if (application != null) app(application, () -> {
            business.sourceAccess(domain,right,false);
            return true;
        });
    }

    public record Scope(String domain, long revision) {}

    public List<Scope> domains(String application) {
        var allowed = app(application, () -> business.list().stream().map(Domain::id).toList());
        return business.list().stream().filter(d -> allowed.contains(d.id()))
                .sorted(Comparator.comparing(Domain::id)).map(d -> new Scope(d.id(),d.revision())).toList();
    }

    private record Ranked(Hit hit, int score) {}

    private List<Ranked> visible(String domain, String query, String application) {
        long now = clock.millis();
        var rows = business.board(domain,false,now,query,null).items();
        var shared = application == null ? rows : app(application,
                () -> business.board(domain,false,now,query,null).items());
        var keys = new HashSet<Ref>();
        shared.forEach(i -> keys.add(new Ref(i.version().key(),i.version().number())));
        var result = new ArrayList<Ranked>();
        var rank = new KeywordRank(query);
        for (var row : rows) {
            var v = row.version();
            var ref = new Ref(v.key(),v.number());
            if (keys.contains(ref)) result.add(new Ranked(new Hit(domain,ref,v.definition().name(),v.definition().description(),
                    row.source(),"/console/business?domain=" + domain + "&key=" + v.key()),rank.definition(v)));
        }
        return result;
    }

    public Hit asset(String domain, String key, String application) {
        return visible(domain,null,application).stream().map(Ranked::hit).filter(h -> h.ref().key().equals(key)).findFirst()
                .orElseThrow(() -> ApiException.forbidden("Unavailable"));
    }

    private static String identifier(Object input) {
        return UUID.nameUUIDFromBytes(Json.write(input).getBytes(StandardCharsets.UTF_8)).toString();
    }

    @Transactional
    public Page search(Search s, String application) {
        check(s.domains() != null && !s.domains().isEmpty() && s.domains().size() <= 20
                && s.domains().stream().allMatch(d -> d != null && d.matches("[a-z][a-z0-9_-]{0,63}"))
                && s.offset() >= 0 && s.limit() > 0 && s.limit() <= 100, "Invalid page");
        check(s.eventId()==null || !s.eventId().isBlank() && s.eventId().length()<=128,"Invalid event");
        var domains = new TreeSet<>(s.domains());
        var results = new ArrayList<Ranked>();
        for (var d : domains) results.addAll(visible(d,s.query(),application));
        var hits = results.stream().sorted(Comparator.comparingInt(Ranked::score).reversed()
                .thenComparing(r -> r.hit().domain()).thenComparing(r -> r.hit().ref().key()))
                .skip(s.offset()).limit(s.limit()).map(Ranked::hit).toList();
        String signature = identifier(s);
        String request = s.eventId() == null ? UUID.randomUUID().toString()
                : identifier(Arrays.asList(user(),application,s.eventId()));
        for (var d : domains) {
            var refs = hits.stream().filter(h -> h.domain().equals(d)).map(Hit::ref).toList();
            String id = request + "/" + d;
            var old = usage.findById(id);
            if (old.isPresent()) {
                var previous = Json.read(old.get().getDocument(),Receipt.class);
                if (!previous.actor().equals(user()) || !Objects.equals(previous.application(),application)
                        || !previous.signature().equals(signature) || !previous.refs().equals(refs))
                    throw ApiException.conflict("Search changed");
                continue;
            }
            var row = new BusinessUsageEntity();
            row.setId(id);
            row.setDomainId(d);
            row.setRequestId(request);
            row.setDocument(Json.write(new Receipt(user(),application,clock.millis(),signature,refs,null)));
            usage.save(row);
        }
        return new Page(request,hits,results.size());
    }

    private BusinessUsageEntity receipt(String domain, String request, String application, Set<Ref> refs) {
        access(domain,application,Right.FEEDBACK);
        var row = usage.findById(request + "/" + domain).orElseThrow(() -> ApiException.forbidden("Unavailable"));
        var data = Json.read(row.getDocument(),Receipt.class);
        if (!data.actor().equals(user()) || !Objects.equals(application,data.application())
                || !data.refs().containsAll(refs) || data.refs().isEmpty()) throw ApiException.forbidden("Unavailable");
        var allowed = visible(domain,null,application).stream().map(r -> r.hit().ref()).toList();
        if (!allowed.containsAll(refs) || Collections.disjoint(allowed,data.refs()))
            throw ApiException.forbidden("Unavailable");
        return row;
    }

    void verify(String domain, String request, String application, Ref ref) {
        receipt(domain,request,application,Set.of(ref));
    }

    @Transactional
    public void answer(String domain, String request, String application, Answer answer) {
        check(answer != null && answer.citations() != null, "Explicit citations required");
        var row = receipt(domain,request,application,answer.citations());
        var r = Json.read(row.getDocument(),Receipt.class);
        if (r.answer() != null && !answer.equals(r.answer())) throw ApiException.conflict("Already answered");
        row.setDocument(Json.write(new Receipt(r.actor(),application,r.created(),r.signature(),r.refs(),answer)));
    }

    public record Health(int searches, int hits, int returned, int cited, Double returnRate,
                         Double citationRate, Map<Rating,Integer> ratings) {}
    private static Double ratio(int n, int d) { return d == 0 ? null : (double)n/d; }

    // 同一个请求可能横跨多个域。先裁剪不可见版本，再对各个分母分别做集合去重。
    @Transactional(readOnly=true)
    public Health health(List<String> domains, Ref filter) {
        check(domains != null && !domains.isEmpty() && (filter == null || domains.size()==1),"Invalid scope");
        var all = new HashSet<String>();
        var hits = new HashSet<String>();
        var returned = new HashSet<String>();
        var cited = new HashSet<String>();
        var ratings = new TreeMap<String,Rating>();
        for (String d : new TreeSet<>(domains)) {
            business.sourceAccess(d,Right.MANAGE,false);
            var visibility = new HashMap<Ref,Boolean>();
            for (var row : usage.findByDomainId(d)) {
                var r = Json.read(row.getDocument(),Receipt.class);
                var refs = r.refs().stream().filter(v -> filter == null || filter.equals(v))
                        .filter(v -> visibility.computeIfAbsent(v,k -> business.canReview(d,k))).toList();
                if (refs.isEmpty() && (filter != null || !r.refs().isEmpty())) continue;
                String id = row.getRequestId();
                all.add(id);
                if (refs.isEmpty()) continue;
                hits.add(id);
                if (r.answer()==null) continue;
                returned.add(id);
                if (!Collections.disjoint(refs,r.answer().citations())) cited.add(id);
                if (r.answer().rating()!=null) ratings.putIfAbsent(id,r.answer().rating());
            }
        }
        var counts = new EnumMap<Rating,Integer>(Rating.class);
        ratings.values().forEach(r -> counts.merge(r,1,Integer::sum));
        return new Health(all.size(),hits.size(),returned.size(),cited.size(),ratio(returned.size(),hits.size()),
                ratio(cited.size(),returned.size()),counts);
    }
}
