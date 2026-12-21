package io.github.melin.lakehouse.rest.service;

import static io.github.melin.lakehouse.rest.service.BusinessSemanticService.check;
import static io.github.melin.lakehouse.rest.service.BusinessSemanticService.user;

import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.entity.ColumnTagEntity;
import org.springframework.data.domain.PageRequest;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.domain.repo.ColumnTagRepository;
import io.github.melin.lakehouse.rest.domain.repo.DatabaseRepository;
import io.github.melin.lakehouse.rest.domain.repo.TableRepository;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.ResourceType;
import io.github.melin.lakehouse.rest.scan.ColumnRefs;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.LanceErrors.LanceException;
import java.time.Clock;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AssetSearchService {
    private final BusinessSemanticService business;
    private final CatalogRepository catalogs;
    private final DatabaseRepository databases;
    private final TableRepository tables;
    private final ColumnTagRepository tags;
    private final AuthorizationService authorization;
    private final GovernanceSchemaService schemas;
    private final DataPolicyService policies;
    private final Clock clock;
    private final AssetSearchExecution execution;

    public enum Kind { TABLE, COLUMN, TAG, TERM, ENTITY, DIMENSION, METRIC, RELATION }
    public record Query(String query, Kind kind, String catalog, String format, String domain,
                        String owner, Integer offset, Integer limit) {
        public Query {
            if (offset == null) offset = 0;
            if (limit == null) limit = 20;
        }

        boolean accepts(Kind type) { return kind == null || kind == type; }
        boolean matches(String filter, String value) {
            return filter == null || filter.isBlank() || filter.strip().equalsIgnoreCase(value);
        }
    }
    public record Hit(Kind kind, String name, String description, String owner, String catalog,
                      String format, String database, String table, String column,
                      String domain, String key, Integer version) {}
    public record Result(List<Hit> hits, int total) {}

    private record Ranked(int score, Hit hit) {}
    private static final Comparator<Ranked> ORDER = Comparator.comparingInt(Ranked::score).reversed()
            .thenComparing(r -> r.hit().kind())
            .thenComparing(r -> r.hit().name())
            .thenComparing(r -> Objects.toString(r.hit().catalog(), ""))
            .thenComparing(r -> Objects.toString(r.hit().database(), ""))
            .thenComparing(r -> Objects.toString(r.hit().table(), ""))
            .thenComparing(r -> Objects.toString(r.hit().column(), ""))
            .thenComparing(r -> Objects.toString(r.hit().domain(), ""))
            .thenComparing(r -> Objects.toString(r.hit().key(), ""));

    private static final int BATCH = 512;
    private record Key(String database, String table) {}

    /** 堆顶为当前窗口最差结果。总数独立累加，超大偏移不会预分配数组或整数溢出。 */
    private static final class Window {
        private final long end;
        private final PriorityQueue<Ranked> best = new PriorityQueue<>(ORDER.reversed());
        private int total;

        Window(Query q) { end = (long) q.offset() + q.limit(); }

        void add(Ranked candidate) {
            total++;
            if (best.size() == end) {
                if (ORDER.compare(candidate, best.element()) >= 0) return;
                best.remove();
            }
            best.add(candidate);
        }

        Result page(Query q) {
            if (q.offset() >= total) return new Result(List.of(), total);
            var hits = new ArrayList<Hit>();
            while (best.size() > q.offset()) hits.add(best.remove().hit());
            Collections.reverse(hits);
            return new Result(List.copyOf(hits), total);
        }
    }

    public Result search(Query q) {
        user();
        check(q != null && q.query() != null && !q.query().isBlank() && q.query().length() <= 128
                && q.limit() > 0 && q.limit() <= 100 && q.offset() >= 0, "Invalid query or page");
        for (String filter : new String[]{q.catalog(), q.format(), q.domain(), q.owner()}) {
            check(filter == null || filter.length() <= 512, "Filter is too long");
        }
        var rank = new KeywordRank(q.query());
        check(!rank.empty(), "Keyword required");
        return execution.read(() -> search(q, rank));
    }

    private Result search(Query q, KeywordRank rank) {
        var matches = new Window(q);
        boolean physical = q.accepts(Kind.TABLE) || q.accepts(Kind.COLUMN) || q.accepts(Kind.TAG);
        if (physical && (q.domain() == null || q.domain().isBlank())) {
            for (var catalog : catalogs.findAll()) {
                if (q.matches(q.catalog(), catalog.getPrefix()) && q.matches(q.format(), catalog.getCatalogFormat())) {
                    collect(q, catalog, rank, matches);
                }
            }
        }
        if (q.kind() == null || !physical) {
            long now = clock.millis();
            for (var domain : business.list()) {
                if (!q.matches(q.domain(), domain.id()) || !q.matches(q.owner(), domain.owner())) continue;
                // board 已核验当前有效版本、域权限、依赖、绑定和列策略。
                for (var item : business.board(domain.id(), false, now, q.query(), null).items()) {
                    var version = item.version();
                    var d = version.definition();
                    Kind kind = Kind.valueOf(d.kind().name());
                    if (!q.accepts(kind)) continue;
                    var c = d.binding() == null ? null : catalogs.findById(d.binding().catalogId()).orElse(null);
                    String prefix = c == null ? null : c.getPrefix();
                    String format = c == null ? null : c.getCatalogFormat();
                    if (!q.matches(q.catalog(), prefix) || !q.matches(q.format(), format)) continue;
                    matches.add(new Ranked(rank.definition(version), new Hit(kind, d.name(), d.description(),
                            domain.owner(), prefix, format, null, null, null, domain.id(), version.key(), version.number())));
                }
            }
        }
        return matches.page(q);
    }

    private void collect(Query q, CatalogEntity catalog, KeywordRank rank, Window matches) {
        String prefix = catalog.getPrefix();
        boolean showTags = q.accepts(Kind.TAG)
                && authorization.allows(prefix, ResourceType.CATALOG, List.of(), null, Access.DESCRIBE);
        if (!showTags && q.kind() == Kind.TAG) return;
        var selector = authorization.tableSelector(prefix);
        var explicit = selector.explicitDatabases();
        if (explicit.isPresent() && explicit.get().isEmpty()) return;
        var scope = showTags || q.accepts(Kind.COLUMN) ? policies.searchPolicies(prefix) : null;
        var byTable = new HashMap<Key, List<ColumnTagEntity>>();
        if (showTags || scope != null && scope.needsTags()) {
            for (var tag : tags.findByCatalogName(prefix)) {
                if (!tag.isEnabled()) continue;
                var key = new Key(tag.getDatabaseName(), tag.getTableName());
                byTable.computeIfAbsent(key, k -> new ArrayList<>()).add(tag);
            }
        }
        if (q.kind() == Kind.TAG && byTable.isEmpty()) return;
        var namespaces = new HashMap<String, String>();
        for (var db : databases.findAllByCatalogIdOrderByNameAsc(catalog.getId())) {
            namespaces.put(db.getId(), db.getName());
        }
        java.util.function.Consumer<TableRepository.SearchRow> collect = row -> {
            String db = namespaces.get(row.databaseId());
            if (db == null || !q.matches(q.owner(), row.owner()) || !selector.test(db, row.name())) return;
            var asset = new Asset(catalog, db, row.table());
            if (q.accepts(Kind.TABLE)) {
                asset.add(matches, rank, Kind.TABLE, row.name(), null, BusinessSemanticService.commentOf(asset.table()));
            }
            if (scope == null) return;
            var labels = byTable.getOrDefault(new Key(db, row.name()), List.of());
            if (q.kind() == Kind.TAG && labels.isEmpty()) return;
            columns(q, rank, matches, asset, scope, labels, showTags);
        };
        if (explicit.isPresent()) {
            namespaces.forEach((id, db) -> {
                if (explicit.get().contains(db)) {
                    collectExplicit(catalog.getId(), id, db, selector, collect);
                }
            });
            return;
        }
        var page = PageRequest.of(0, BATCH);
        String after = "";
        while (true) {
            var rows = tables.searchRows(catalog.getId(), after, page);
            rows.forEach(collect);
            if (rows.size() < BATCH) break;
            after = rows.get(rows.size() - 1).id();
        }
    }

    /** 先按唯一索引读取表名，再用原始名称取回可见表。数据库排序规则不能替代 Java 的权限判定。 */
    private void collectExplicit(String catalog, String id, String db, AuthorizationService.TableSelector selector,
                                 java.util.function.Consumer<TableRepository.SearchRow> collect) {
        var page = PageRequest.of(0, 2048);
        String after = "";
        while (true) {
            var names = tables.searchNames(catalog, id, after, page);
            var allowed = names.stream().filter(name -> selector.test(db, name)).toList();
            for (int i = 0; i < allowed.size(); i += BATCH) {
                tables.searchNamedRows(catalog, id, allowed.subList(i, Math.min(i + BATCH, allowed.size())))
                        .forEach(collect);
            }
            if (names.size() < page.getPageSize()) return;
            after = names.get(names.size() - 1);
        }
    }

    private void columns(Query q, KeywordRank rank, Window matches, Asset asset, DataPolicyService.SearchPolicies scope,
                         List<ColumnTagEntity> labels, boolean showTags) {
        var table = asset.table();
        var visible = new HashSet<String>();
        try {
            var schema = schemas.searchSchema(table);
            var policy = scope.preview(asset.database(), table, schema, TagMaskExpander.loaded(labels, schema));
            for (var col : schema.columns()) {
                if (policy != null && (policy.hiddenColumns().contains(col.name())
                        || policy.masks().containsKey(col.name()))) continue;
                if (showTags && !labels.isEmpty()) visible.add(col.name());
                if (q.accepts(Kind.COLUMN)) {
                    asset.add(matches, rank, Kind.COLUMN, col.name(), col.name(), col.comment());
                }
            }
        } catch (ApiException | LanceException unavailable) {
            // 无法解析列或策略时，不回退到原始 schema 或未校验的标签。
            return;
        }
        if (!showTags) return;
        for (var tag : labels) {
            String column = tag.getColumnName();
            if (!ColumnRefs.isTableLevel(column) && !visible.contains(column)) continue;
            if (!ColumnRefs.hash(asset.catalog().getPrefix(), asset.database(), table.getName(), column)
                    .equals(tag.getColumnRefHash())) continue;
            asset.add(matches, rank, Kind.TAG, tag.getTagKey(), column, tag.getTagValue());
        }
    }

    private record Asset(CatalogEntity catalog, String database, TableEntity table) {
        void add(Window matches, KeywordRank rank, Kind kind, String name, String column, String text) {
            String path = null;
            if (kind != Kind.TAG && rank.qualified()) {
                path = catalog.getPrefix() + "." + database + "." + table.getName();
                if (!ColumnRefs.isTableLevel(column)) path += "." + column;
            }
            int score = rank.score(name, path, List.of(), text);
            if (score > 0) {
                matches.add(new Ranked(score, new Hit(kind, name, text, table.getOwner(), catalog.getPrefix(),
                        catalog.getCatalogFormat(), database, table.getName(), column, null, null, null)));
            }
        }
    }
}
