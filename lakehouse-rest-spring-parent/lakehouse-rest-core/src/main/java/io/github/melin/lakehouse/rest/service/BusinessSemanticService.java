package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.BusinessDomainEntity;
import io.github.melin.lakehouse.rest.domain.entity.BusinessVersionEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.domain.repo.*;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.ResourceType;
import io.github.melin.lakehouse.rest.support.*;
import java.time.Clock;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BusinessSemanticService {
    private final BusinessDomainRepository domains;
    private final CatalogRepository catalogs;
    private final DatabaseRepository databases;
    private final TableRepository tables;
    private final AuthorizationService authorization;
    private final GovernanceSchemaService schemas;
    private final DataPolicyService policies;
    private final Clock clock;
    private final BusinessVersionRepository snapshots;

    public enum Right { READ, FEEDBACK, CONTRIBUTE, PUBLISH, MANAGE }
    public enum Kind { TERM, ENTITY, DIMENSION, METRIC, RELATION }
    public enum State { DRAFT, REVIEW, RETURNED, PUBLISHED }
    public enum Action { SAVE, SUBMIT, RETURN, PUBLISH, ROLLBACK, GRANT }
    public record Binding(String catalogId, String tableId, Integer fieldId) {}
    public record Definition(Kind kind, String name, List<String> aliases, String description,
                             Binding binding, String grain, String aggregate, Integer timeField,
                             String cardinality, List<String> dependencies, String filter,
                             String rule, String evidence, Long start, Long end) {
        public Definition {
            aliases = aliases == null ? List.of() : List.copyOf(aliases);
            dependencies = dependencies == null ? List.of() : List.copyOf(dependencies);
        }
    }
    public record Version(String key, int number, State state, Definition definition, String author,
                          long created, String reviewer, Long reviewed, String reason, Map<String, Integer> pins,
                          String type) {}
    public record Book(Map<String, Set<Right>> grants, List<Version> versions) {}
    public record Command(Long revision, Action action, String key, Integer number, Definition definition,
                          String reason, String principal, Set<Right> rights) {}
    public record Domain(String id, String owner, long revision, Set<Right> rights) {}
    public record Source(String name, String column, String type) {}
    public record Item(Version version, Source source, boolean valid, Set<String> impact, List<String> changes) {}
    public record Board(Domain domain, List<Item> items, Map<String, Set<Right>> grants) {}

    static String user() {
        String actor = RequestContext.principal();
        if (actor == null || actor.isBlank() || "anonymous".equalsIgnoreCase(actor)) {
            throw ApiException.forbidden("An identified principal is required");
        }
        return actor;
    }

    static void check(boolean ok, String error) {
        if (!ok) throw ApiException.badRequest(error);
    }

    private static boolean filled(String s) { return s != null && !s.isBlank(); }
    private static String norm(String value) { return value.strip().toLowerCase(Locale.ROOT); }

    private record Header(Map<String, Set<Right>> grants, long revision) {}
    private record Identity(String key, int number) {}

    private boolean inline(BusinessDomainEntity domain) {
        return Json.readTree(domain.getDocument()).has("versions");
    }

    private Book permissions(BusinessDomainEntity domain) {
        if (inline(domain)) return Json.read(domain.getDocument(), Book.class);
        var header = Json.read(domain.getDocument(), Header.class);
        return new Book(header.grants(), List.of());
    }

    private Book book(BusinessDomainEntity domain) {
        var data = permissions(domain);
        if (inline(domain)) return data;
        // 以已读取的域修订号为上界，避免拼接出跨事务的授权与版本。
        var latest = new LinkedHashMap<Identity, Version>();
        for (var row : snapshots.findByDomainIdAndDomainRevisionLessThanEqualOrderByDomainRevisionAscIdAsc(
                domain.getId(), domain.getRevision())) {
            latest.put(new Identity(row.getDefinitionKey(), row.getVersionNo()), Json.read(row.getPayload(), Version.class));
        }
        return new Book(data.grants(), List.copyOf(latest.values()));
    }

    private void append(String id, long revision, Version version) {
        String payload = Json.write(version);
        check(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 60000, "Version capacity exceeded");
        var row = new BusinessVersionEntity();
        row.setDomainId(id);
        row.setDomainRevision(revision);
        row.setDefinitionKey(version.key());
        row.setVersionNo(version.number());
        row.setPayload(payload);
        snapshots.save(row);
    }

    private Domain describe(BusinessDomainEntity entity, Book book) {
        var actor = user();
        var rights = actor.equals(entity.getOwner()) || authorization.isServiceAdmin(actor)
                ? EnumSet.allOf(Right.class) : EnumSet.noneOf(Right.class);
        rights.addAll(book.grants().getOrDefault(actor, Set.of()));
        if (!rights.isEmpty()) rights.add(Right.READ);
        return new Domain(entity.getId(), entity.getOwner(), entity.getRevision(), rights);
    }

    private static void require(Domain domain, Right right) {
        if (!domain.rights().contains(right)) throw ApiException.forbidden("Missing business domain permission");
    }

    void sourceAccess(String id, Right right, boolean lock) {
        var entity = (lock ? domains.findLockedById(id) : domains.findById(id))
                .orElseThrow(() -> ApiException.forbidden("Unknown domain"));
        require(describe(entity, permissions(entity)), right);
    }

    String tableDescription(Binding binding) {
        check(binding.tableId() != null && binding.catalogId() != null && binding.fieldId() == null,
                "Table binding required");
        var table = tables.findById(binding.tableId())
                .filter(t -> binding.catalogId().equals(t.getCatalogId()))
                .orElseThrow(() -> ApiException.forbidden("Source unavailable"));
        var prefix = catalogs.findById(binding.catalogId()).orElseThrow().getPrefix();
        var db = databases.findById(table.getDatabaseId()).orElseThrow().getName();
        authorization.require(prefix, ResourceType.TABLE, List.of(db.split("\\.")), table.getName(),
                Access.SELECT, "read knowledge source");
        policies.previewPolicyOf(prefix, db, table.getName());
        return commentOf(table);
    }

    static String commentOf(TableEntity table) {
        String comment = table.getPropertiesJson().get("comment");
        if (comment == null && table.getSchemaDoc() != null && !table.getSchemaDoc().isBlank()) {
            var value = Json.readTree(table.getSchemaDoc()).get("comment");
            if (value != null && value.isString()) comment = value.asString();
        }
        return comment == null ? "" : comment;
    }

    public List<Domain> list() {
        return domains.findAll().stream().map(d -> describe(d, permissions(d)))
                .filter(d -> !d.rights().isEmpty()).toList();
    }

    @Transactional
    public Domain create(String id, String owner) {
        authorization.requireServiceAdmin("create business domain");
        user();
        check(id != null && id.matches("[a-z][a-z0-9_-]{0,63}") && filled(owner) && owner.length() <= 255, "Invalid domain or owner");
        if (domains.existsById(id)) throw ApiException.conflict("Domain exists");
        var entity = new BusinessDomainEntity();
        entity.setId(id);
        entity.setOwner(owner);
        var book = new Book(Map.of(), List.of());
        entity.setDocument(Json.write(new Header(book.grants(), 0)));
        return describe(domains.saveAndFlush(entity), book);
    }

    public record Asset(String catalogId, String tableId, String name, Map<Integer,String> fields,
                        Set<String> domains, boolean unclassified) {}

    public List<Asset> assets(String id, String prefix) {
        var domain = domains.findById(id).orElseThrow(() -> ApiException.forbidden("Unknown domain"));
        require(describe(domain, permissions(domain)), Right.CONTRIBUTE);
        var catalog = catalogs.findByPrefix(prefix).orElseThrow(() -> ApiException.forbidden("Unavailable catalog"));
        var memberships = new HashMap<String, Set<String>>();
        var assigned = new HashSet<String>();
        for (var other : domains.findAll()) {
            var data = book(other);
            boolean readable = !describe(other, data).rights().isEmpty();
            for (var v : data.versions()) {
                var binding = v.definition().binding();
                if (binding == null || !catalog.getId().equals(binding.catalogId())
                        || active(data, v.key(), clock.millis()) != v) continue;
                assigned.add(binding.tableId());
                if (readable) {
                    try {
                        if (valid(data, v, clock.millis(), new HashMap<>())) {
                            memberships.computeIfAbsent(binding.tableId(), k -> new TreeSet<>()).add(other.getId());
                        }
                    } catch (ApiException denied) { /* 无权查看的归属不参与反查 */ }
                }
            }
        }
        var results = new ArrayList<Asset>();
        for (var t : tables.findAllByCatalogIdOrderByDatabaseIdAscNameAsc(catalog.getId())) {
            var db = databases.findById(t.getDatabaseId()).orElseThrow().getName();
            if (!authorization.allows(prefix, ResourceType.TABLE, List.of(db.split("\\.")), t.getName(), Access.SELECT)) continue;
            try {
                var p = policies.previewPolicyOf(prefix, db, t.getName());
                var fields = new TreeMap<Integer,String>();
                var seen = new HashSet<Integer>();
                for (var col : schemas.identifiedColumns(t)) {
                    if (col.id() == null) continue;
                    if (!seen.add(col.id())) fields.remove(col.id());
                    else if (p == null || !p.hiddenColumns().contains(col.name()) && !p.masks().containsKey(col.name())) {
                        fields.put(col.id(), col.name());
                    }
                }
                results.add(new Asset(catalog.getId(), t.getId(), prefix + "." + db + "." + t.getName(),
                        fields, memberships.getOrDefault(t.getId(), Set.of()),
                        authorization.isServiceAdmin(user()) && !assigned.contains(t.getId())));
            } catch (ApiException unavailable) { /* 不回显无权或无法解析的资产 */ }
        }
        return results;
    }

    // 已删除的对象和无权查看的对象分别处理，后者连业务别名都不能返回。
    private Source resolve(Definition d) {
        Binding b = d.binding();
        if (b == null) return null;
        var t = tables.findById(b.tableId()).orElse(null);
        if (t == null || !t.getCatalogId().equals(b.catalogId())) return null;
        var c = catalogs.findById(b.catalogId()).orElseThrow().getPrefix();
        var db = databases.findById(t.getDatabaseId()).orElseThrow().getName();
        // 列表会跳过不可见绑定。跨事务代理抛出的拒绝会把整个只读查询标记为回滚。
        if (!authorization.allows(c, ResourceType.TABLE, List.of(db.split("\\.")), t.getName(), Access.SELECT))
            throw ApiException.forbidden("Restricted binding");
        var policy = policies.previewPolicyOf(c, db, t.getName());
        String name = c + "." + db + "." + t.getName();
        if (b.fieldId() == null && d.timeField() == null) return new Source(name, null, "TABLE");
        var columns = schemas.identifiedColumns(t);
        var types = PolicyExpressions.SchemaView.fromColumns(columns).types();
        String field = null;
        for (Integer id : new Integer[] { b.fieldId(), d.timeField() }) {
            if (id == null) continue;
            var matches = columns.stream().filter(f -> id.equals(f.id())).toList();
            if (matches.size() != 1) return null;
            String col = matches.get(0).name();
            if (policy != null && (policy.hiddenColumns().contains(col) || policy.masks().containsKey(col))) {
                throw ApiException.forbidden("Restricted binding");
            }
            if (id.equals(d.timeField()) && !Set.of("DATE", "TIMESTAMP").contains(types.get(col))) return null;
            if (id.equals(d.timeField()) && "PAID_CUSTOMERS".equals(d.aggregate())
                    && !"TIMESTAMP".equals(types.get(col))) return null;
            if (id.equals(b.fieldId())) field = col;
        }
        return new Source(name, field, field == null ? "TABLE" : types.get(field));
    }

    private static Version active(Book book, String key, long at) {
        // 后续开放区间的发布从生效时刻取代旧版，旧快照保持不可变。
        Version latest = null;
        for (Version v : book.versions()) {
            if (v.key().equals(key) && v.state() == State.PUBLISHED && start(v) <= at) latest = v;
        }
        return latest != null && (latest.definition().end() == null || latest.definition().end() > at) ? latest : null;
    }

    private static long start(Version v) {
        return Math.max(v.reviewed(), Objects.requireNonNullElse(v.definition().start(), 0L));
    }

    private static Version find(Book b, String key, int number) {
        return b.versions().stream().filter(v -> v.key().equals(key) && v.number() == number).findFirst()
                .orElseThrow(() -> ApiException.badRequest("Unknown version"));
    }

    private static Set<String> names(Definition d) {
        check(d != null && d.kind() != null && filled(d.name()), "Name and kind required");
        var result = new HashSet<String>();
        result.add(norm(d.name()));
        for (String alias : d.aliases()) check(filled(alias) && result.add(norm(alias)), "Duplicate alias");
        return result;
    }

    private static void validate(Definition d, Source s) {
        check(d.binding() == null || s != null, "Missing or ambiguous field identity");
        check(d.kind() == Kind.TERM || d.kind() == Kind.RELATION || s != null, "Asset required");
        check(d.end() == null || d.start() == null || d.start() < d.end(), "Invalid interval");
        check(d.timeField() == null || s != null, "Time field requires an asset");
        check(d.cardinality() == null || d.kind() == Kind.RELATION, "Cardinality requires a relation");
        check(d.filter() == null || Set.of("IS_NULL", "IS_NOT_NULL").contains(d.filter())
                && s != null && s.column() != null, "Unsupported filter");
        if (d.kind() == Kind.METRIC) {
            check(filled(d.grain()) && filled(d.aggregate())
                    && Set.of("SUM","AVG","COUNT","MIN","MAX","PAID_CUSTOMERS").contains(d.aggregate()), "Invalid grain or aggregate");
            if ("PAID_CUSTOMERS".equals(d.aggregate())) {
                check(d.timeField() != null && d.dependencies().size()==3 && d.filter()==null
                        && "STRING".equals(s.type()), "Payment metric needs customer key, time, relation, status and test flag");
                return;
            }
            check("COUNT".equals(d.aggregate()) || Set.of("INTEGER","DECIMAL","FLOAT").contains(s.type()),
                    "Numeric field required");
        } else check(d.aggregate() == null, "Only metrics may aggregate");
        if (d.kind() == Kind.DIMENSION) check(s.column() != null, "Dimension needs a field");
        if (d.kind() == Kind.RELATION) {
            check(d.dependencies().size() == 2 && ("ONE_TO_ONE".equals(d.cardinality())
                    || "MANY_TO_ONE".equals(d.cardinality())), "Unsafe join cardinality or endpoints");
        }
    }

    private static boolean depends(Book b, Version v, String key, Set<String> visited) {
        if (!visited.add(v.key() + ":" + v.number())) return false;
        for (var e : v.pins().entrySet()) {
            if (e.getKey().equals(key) || depends(b, find(b, e.getKey(), e.getValue()), key, visited)) return true;
        }
        return false;
    }

    private boolean valid(Book b, Version v, long at, Map<Version, Boolean> cache) {
        if (cache.containsKey(v)) return cache.get(v);
        var src = resolve(v.definition());
        boolean ok = v.definition().binding() == null || src != null && v.type().equals(src.type());
        for (var pin : v.pins().entrySet()) {
            var frozen = find(b, pin.getKey(), pin.getValue());
            var live = active(b, pin.getKey(), at);
            ok &= valid(b, frozen, at, cache);
            if (live == null || !compatible(frozen, live)) ok = false;
            else ok &= valid(b, live, at, cache);
        }
        cache.put(v, ok);
        return ok;
    }

    public record Ref(String key, int number) {}

    boolean canReview(String domain, Ref ref) {
        var entity = domains.findById(domain).orElseThrow();
        var data = book(entity);
        require(describe(entity,data),Right.MANAGE);
        try {
            var v = find(data,ref.key(),ref.number());
            return v.state()==State.PUBLISHED && valid(data,v,start(v),new HashMap<>());
        } catch (ApiException unavailable) {
            return false;
        }
    }

    private static List<String> changes(Definition a, Definition b) {
        if (a == null) return List.of("created");
        var before = Json.read(Json.write(a), Map.class);
        var after = Json.read(Json.write(b), Map.class);
        var keys = new TreeSet<String>();
        for (var k : before.keySet()) keys.add(k.toString());
        for (var k : after.keySet()) keys.add(k.toString());
        return keys.stream().filter(k -> !Objects.equals(before.get(k), after.get(k))).toList();
    }

    private static boolean compatible(Version a, Version b) {
        return a.pins().equals(b.pins()) && changes(a.definition(), b.definition()).stream()
                .allMatch(Set.of("description","aliases","evidence","start","end")::contains);
    }
    public Board board(String id, boolean history, long at, String query, String table) {
        var entity = domains.findById(id).orElseThrow(() -> ApiException.forbidden("Unknown domain"));
        var b = book(entity);
        var domain = describe(entity, b);
        require(domain, Right.READ);
        if (history && !domain.rights().contains(Right.CONTRIBUTE)) require(domain, Right.PUBLISH);
        var visible = new LinkedHashMap<Version, Boolean>();
        var cache = new HashMap<Version, Boolean>();
        for (var v : b.versions()) {
            if (!history && active(b, v.key(), at) != v) continue;
            try {
                boolean ok = valid(b, v, at, cache);
                if (ok || history) visible.put(v, ok);
            } catch (ApiException unavailable) {
                // 不把无权访问的对象、别名或依赖计入数量。
            }
        }
        var rank = new KeywordRank(query);
        var items = new ArrayList<Item>();
        for (var v : visible.keySet()) {
            var d = v.definition();
            if (rank.definition(v) == 0) continue;
            if (filled(table) && (d.binding() == null || !table.equals(d.binding().tableId()))) continue;
            var impact = new TreeSet<String>();
            Version previous = null;
            for (var other : visible.keySet()) {
                if (other.key().equals(v.key())) {
                    if (other.number() < v.number()) previous = other;
                } else if (depends(b, other, v.key(), new HashSet<>())) impact.add(other.key());
            }
            items.add(new Item(v, resolve(d), visible.get(v), impact,
                    history ? changes(previous == null ? null : previous.definition(), d) : List.of()));
        }
        if (filled(query)) {
            items.sort(Comparator.comparingInt((Item item) -> rank.definition(item.version())).reversed()
                    .thenComparing(item -> item.version().key()));
        }
        return new Board(domain, items, domain.rights().contains(Right.MANAGE) ? b.grants() : Map.of());
    }

    @Transactional
    public Domain change(String id, Command cmd) {
        var entity = domains.findLockedById(id).orElseThrow(() -> ApiException.forbidden("Unknown domain"));
        var b = book(entity);
        var domain = describe(entity, b);
        check(cmd.action() != null, "Action required");
        require(domain, switch (cmd.action()) {
            case GRANT -> Right.MANAGE;
            case PUBLISH, RETURN -> Right.PUBLISH;
            default -> Right.CONTRIBUTE;
        });
        if (!Objects.equals(cmd.revision(), domain.revision())) throw ApiException.conflict("Stale revision");
        var grants = new TreeMap<>(b.grants());
        var versions = new ArrayList<>(b.versions());
        if (cmd.action() == Action.GRANT) {
            check(filled(cmd.principal()) && cmd.rights() != null && !cmd.principal().equals(domain.owner()),
                    "Invalid delegation");
            if (cmd.rights().isEmpty()) grants.remove(cmd.principal());
            else grants.put(cmd.principal(), cmd.rights());
        } else {
            mutate(b, versions, cmd);
        }
        // V15 行在首次成功修改时迁移，原状态和本次变更分别记入各自的修订号。
        if (inline(entity)) {
            for (var previous : b.versions()) append(id, domain.revision(), previous);
        }
        long next = domain.revision() + 1;
        for (int i = 0; i < versions.size(); i++) {
            if (i >= b.versions().size() || !versions.get(i).equals(b.versions().get(i))) {
                append(id, next, versions.get(i));
            }
        }
        String json = Json.write(new Header(grants, next));
        check(json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 60000, "Domain capacity exceeded");
        entity.setDocument(json);
        return describe(domains.saveAndFlush(entity), new Book(grants, versions));
    }

    private void mutate(Book b, List<Version> versions, Command cmd) {
        String key = cmd.key();
        check(key != null && key.matches("[a-z][a-z0-9_-]{0,63}"), "Invalid key");
        var own = versions.stream().filter(v -> v.key().equals(key)).toList();
        Version last = own.isEmpty() ? null : own.get(own.size() - 1);
        long now = clock.millis();
        if (cmd.action() == Action.SAVE || cmd.action() == Action.ROLLBACK) {
            check(last == null || last.state() != State.REVIEW, "Review in progress");
            if (cmd.action() == Action.SAVE && last != null && !Objects.equals(cmd.number(), last.number() + 1)) {
                throw ApiException.conflict("Key already exists. Specify the next version to revise it");
            }
            Definition d = cmd.definition();
            if (cmd.action() == Action.ROLLBACK) {
                check(cmd.number() != null, "Source version required");
                var source = find(b, key, cmd.number());
                check(source.state() == State.PUBLISHED, "Only published versions may be restored");
                var old = source.definition();
                check(valid(b, source, now, new HashMap<>()), "Restore requires valid original dependencies");
                d = new Definition(old.kind(), old.name(), old.aliases(), old.description(), old.binding(),
                        old.grain(), old.aggregate(), old.timeField(), old.cardinality(), old.dependencies(),
                        old.filter(), old.rule(), old.evidence(), null, null);
            }
            var labels = names(d);
            for (var v : versions) {
                if (!key.equals(v.key())) check(Collections.disjoint(names(v.definition()), labels), "Name or alias reserved");
                else {
                    check(d.kind() == v.definition().kind(), "Key already has a different kind");
                    valid(b, v, now, new HashMap<>());
                }
            }
            check(d.binding() == null || filled(d.binding().catalogId()) && filled(d.binding().tableId()), "Invalid binding");
            var src = resolve(d);
            validate(d, src);
            var pins = new TreeMap<String, Integer>();
            for (String dep : d.dependencies()) {
                check(!key.equals(dep) && !pins.containsKey(dep), "Duplicate or cyclic dependency");
                var target = active(b, dep, now);
                check(target != null && valid(b, target, now, new HashMap<>()), "Unavailable dependency");
                check(!depends(b, target, key, new HashSet<>()), "Cyclic dependency");
                check(d.kind() != Kind.RELATION || target.definition().kind() == Kind.ENTITY, "Expect entity endpoints");
                pins.put(dep, target.number());
            }
            var draft = new Version(key, own.size()+1, State.DRAFT, d, user(), now, null, null,
                    cmd.action() == Action.ROLLBACK ? "Rollback v" + cmd.number() : null,
                    pins, src == null ? null : src.type());
            if ("PAID_CUSTOMERS".equals(d.aggregate())) {
                Map<String,Version> live = new HashMap<>();
                for (var v : b.versions()) live.computeIfAbsent(v.key(),name -> active(b,name,now));
                var plan = PaymentMetricPlan.compile(draft,live);
                check("ICEBERG".equals(catalogs.findById(plan.orders().catalogId()).orElseThrow().getCatalogFormat())
                        && "PAIMON".equals(catalogs.findById(plan.customers().catalogId()).orElseThrow().getCatalogFormat()),
                        "Expected Iceberg orders and Paimon customers");
            }
            versions.add(draft);
            return;
        }
        if (last == null || !Objects.equals(cmd.number(), last.number())) throw ApiException.conflict("Stale version");
        boolean submit = cmd.action() == Action.SUBMIT;
        check(last.state() == (submit ? State.DRAFT : State.REVIEW), "Invalid workflow transition");
        if (submit != user().equals(last.author())) throw ApiException.forbidden("Author and reviewer must differ");
        boolean ok = valid(b, last, now, new HashMap<>());
        check(ok || cmd.action() == Action.RETURN, "Broken dependency or binding");
        if (!submit) check(filled(cmd.reason()), "Review reason required");
        if (cmd.action() == Action.PUBLISH) {
            long start = Math.max(now, Objects.requireNonNullElse(last.definition().start(), 0L));
            check(last.definition().end() == null || start < last.definition().end(), "Expired interval");
            for (var v : own) if (v.state() == State.PUBLISHED) {
                check(start > start(v) && (v.definition().end() == null || start >= v.definition().end()),
                        "Overlapping effective intervals");
            }
        }
        State state = submit ? State.REVIEW : cmd.action() == Action.RETURN ? State.RETURNED : State.PUBLISHED;
        versions.set(versions.indexOf(last), new Version(key, last.number(), state,
                last.definition(), last.author(), last.created(), submit ? null : user(), submit ? null : now,
                submit ? last.reason() : cmd.reason(), last.pins(), last.type()));
    }
}
