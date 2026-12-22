package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.entity.ColumnTagEntity;
import org.springframework.data.domain.PageRequest;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.domain.repo.ColumnTagRepository;
import io.github.melin.lakehouse.rest.domain.repo.DatabaseRepository;
import io.github.melin.lakehouse.rest.domain.repo.TableRepository;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.ResourceType;
import io.github.melin.lakehouse.rest.scan.ColumnRefs;
import io.github.melin.lakehouse.rest.scan.ScanColumn;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.LanceErrors.LanceException;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AssetSearchService {
    private final CatalogRepository catalogs;
    private final DatabaseRepository databases;
    private final TableRepository tables;
    private final ColumnTagRepository tags;
    private final AuthorizationService authorization;
    private final GovernanceSchemaService schemas;
    private final DataPolicyService policies;
    private final AssetSearchExecution execution;

    public enum Kind { TABLE, COLUMN, TAG }
    public record Query(String query, Kind kind, String catalog, String format,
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
                      String format, String database, String table, String column) {}
    public record Result(List<Hit> hits, int total) {}

    private record Pending(String catalog, String database, String id, long bytes,
                           Predicate<TableRepository.SearchRow> visible) {}
    private record Ranked(int score, Hit hit, Pending pending) {}
    private static final Comparator<Ranked> ORDER = Comparator.comparingInt(Ranked::score).reversed()
            .thenComparing(r -> r.hit().kind())
            .thenComparing(r -> r.hit().name())
            .thenComparing(r -> Objects.toString(r.hit().catalog(), ""))
            .thenComparing(r -> Objects.toString(r.hit().database(), ""))
            .thenComparing(r -> Objects.toString(r.hit().table(), ""))
            .thenComparing(r -> Objects.toString(r.hit().column(), ""));

    private static final int BATCH = 512;
    private static final int COMPACT_SCHEMA = TableRepository.SEARCH_INLINE_BYTES;
    private record Key(String database, String table) {}

    /** 堆顶为当前窗口最差结果。总数独立累加，超大偏移不会预分配数组或整数溢出。 */
    private final class Window {
        private final long end;
        private final PriorityQueue<Ranked> best = new PriorityQueue<>(ORDER.reversed());
        private int total;
        private final boolean defer;

        Window(Query q, boolean defer) {
            end = (long) q.offset() + q.limit();
            this.defer = defer;
        }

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
            var page = new ArrayList<Ranked>();
            while (best.size() > q.offset()) page.add(best.remove());
            Collections.reverse(page);
            var hits = new ArrayList<Hit>();
            var groups = new LinkedHashMap<String, List<Pending>>();
            var positions = new HashMap<String, Integer>();
            for (var item : page) {
                var ref = item.pending();
                if (ref != null) {
                    positions.put(ref.id(), hits.size());
                    groups.computeIfAbsent(ref.catalog(), k -> new ArrayList<>()).add(ref);
                }
                hits.add(item.hit());
            }
            for (var group : groups.entrySet()) {
                var comments = new TableComments();
                var refs = group.getValue();
                loadBatches(group.getKey(), refs, row -> {
                    var index = positions.get(row.id());
                    if (index == null) return false;
                    var ref = page.get(index).pending();
                    return ref.database().equals(row.databaseId()) && ref.visible().test(row);
                }, row -> {
                    int index = positions.get(row.id());
                    var hit = hits.get(index);
                    if (!hit.name().equals(row.name()) || !Objects.equals(hit.owner(), row.owner())) return;
                    hits.set(index, new Hit(hit.kind(), hit.name(), comments.read(row), hit.owner(),
                            hit.catalog(), hit.format(), hit.database(), hit.table(), null));
                    positions.remove(row.id());
                });
            }
            // 回查前发生删除、改名或权限变化，交给普通扫描重新计算总数及分页。
            return positions.isEmpty() ? new Result(List.copyOf(hits), total) : null;
        }
    }

    /** 仅在本次目录遍历中复用相邻的相同 schema，表属性注释始终优先。 */
    private static final class TableComments {
        private String previous;
        private String comment;

        String read(TableRepository.SearchRow row) {
            String override = row.properties().get("comment");
            if (override != null) return override;
            String doc = row.schemaDoc();
            if (doc == null || doc.isBlank()) return "";
            if (!doc.equals(previous)) {
                comment = SearchSchemaText.comment(doc);
                previous = doc;
            }
            return comment;
        }
    }

    /** 仅复用同一目录本次遍历中内容相同的内联列定义。授权、绑定和标签仍逐表校验。 */
    private static final class InlineColumns {
        private String previous;
        private List<ScanColumn> columns;
        private SearchSchemaText.Projection wide;

        SearchSchemaText.Projection project(String doc) {
            if (!doc.equals(previous)) {
                wide = SearchSchemaText.read(doc, true);
                previous = doc;
                columns = wide.columns();
            }
            return wide;
        }

        List<ScanColumn> read(String doc, GovernanceSchemaService.SearchSchema schema) {
            if (doc == null || doc.isBlank()) return schema.columns();
            if (!doc.equals(previous)) {
                if (doc.length() > COMPACT_SCHEMA) return project(doc).columns();
                columns = schema.columns();
                previous = doc;
            }
            return columns;
        }
    }

    private static void check(boolean ok, String error) {
        if (!ok) throw ApiException.badRequest(error);
    }

    public Result search(Query q) {
        String actor = RequestContext.principal();
        if (actor == null || actor.isBlank() || "anonymous".equalsIgnoreCase(actor)) {
            throw ApiException.forbidden("An identified principal is required");
        }
        check(q != null && q.query() != null && !q.query().isBlank() && q.query().length() <= 128
                && q.limit() > 0 && q.limit() <= 100 && q.offset() >= 0, "Invalid query or page");
        for (String filter : new String[]{q.catalog(), q.format(), q.owner()}) {
            check(filter == null || filter.length() <= 512, "Filter is too long");
        }
        var rank = new KeywordRank(q.query());
        check(!rank.empty(), "Keyword required");
        return execution.read(() -> {
            var result = search(q, rank, q.kind() == Kind.TABLE);
            return result != null ? result : search(q, rank, false);
        });
    }

    private Result search(Query q, KeywordRank rank, boolean defer) {
        var matches = new Window(q, defer);
        for (var catalog : catalogs.findAll()) {
            if (q.matches(q.catalog(), catalog.getPrefix()) && q.matches(q.format(), catalog.getCatalogFormat())) {
                collect(q, catalog, rank, matches);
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
            for (var tag : tags.findByCatalogNameAndEnabledTrue(prefix)) {
                if (!tag.isEnabled()) continue;
                var key = new Key(tag.getDatabaseName(), tag.getTableName());
                byTable.computeIfAbsent(key, k -> new ArrayList<>()).add(tag);
            }
        }
        if (q.kind() == Kind.TAG) {
            // 只淘汰不可能命中的整张表。候选表仍保留全部标签，防止漏算非命中标签触发的脱敏。
            byTable.values().removeIf(labels -> labels.stream().noneMatch(
                    tag -> rank.score(tag.getTagKey(), null, tag.getTagValue()) > 0));
            if (byTable.isEmpty()) return;
        }
        var namespaces = new HashMap<String, String>();
        for (var db : databases.findAllByCatalogIdOrderByNameAsc(catalog.getId())) {
            namespaces.put(db.getId(), db.getName());
        }
        var comments = new TableComments();
        var inline = new InlineColumns();
        Predicate<TableRepository.SearchRow> visible = row -> {
            String db = namespaces.get(row.databaseId());
            return db != null && q.matches(q.owner(), row.owner()) && selector.test(db, row.name());
        };
        Predicate<TableRepository.SearchRow> needsSchema = row -> {
            if (!visible.test(row)) return false;
            String db = namespaces.get(row.databaseId());
            if (q.kind() == Kind.TAG) return byTable.containsKey(new Key(db, row.name()));
            if (!matches.defer || !row.deferred()) return true;
            var asset = new Asset(catalog, db, row);
            var override = row.properties().get("comment");
            if (override != null) {
                asset.add(matches, rank, Kind.TABLE, row.name(), null, override);
                return false;
            }
            // 名称或完整路径已命中时，注释不会提高分数，仅展示页需要它。
            int score = rank.scoreWithoutDescription(row.name(), asset.path(rank, Kind.TABLE, null));
            if (score == 0) return true;
            var hit = new Hit(Kind.TABLE, row.name(), null, row.owner(), prefix,
                    catalog.getCatalogFormat(), db, row.name(), null);
            matches.add(new Ranked(score, hit, new Pending(catalog.getId(), row.databaseId(),
                    row.id(), row.schemaBytes(), visible)));
            return false;
        };
        Consumer<List<TableRepository.SearchRow>> collect = rows -> collectPage(catalog.getId(), rows, needsSchema, visible, row -> {
            String db = namespaces.get(row.databaseId());
            var asset = new Asset(catalog, db, row);
            if (q.accepts(Kind.TABLE)) {
                String doc = row.schemaDoc();
                String comment = q.accepts(Kind.COLUMN) && doc != null && doc.length() > COMPACT_SCHEMA
                        && !doc.isBlank() && row.properties().get("comment") == null
                        ? inline.project(doc).comment() : comments.read(row);
                asset.add(matches, rank, Kind.TABLE, row.name(), null, comment);
            }
            if (scope == null) return;
            var labels = byTable.getOrDefault(new Key(db, row.name()), List.of());
            if (q.kind() == Kind.TAG && labels.isEmpty()) return;
            columns(q, rank, matches, asset, scope, labels, showTags, inline);
        });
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
            collect.accept(rows);
            if (rows.size() < page.getPageSize()) break;
            after = rows.get(rows.size() - 1).id();
            // 小元数据页减少数据库往返，宽表批次回到初始大小。始终按实际请求的页长判定末页。
            boolean compact = rows.stream().allMatch(row ->
                    row.schemaBytes() <= COMPACT_SCHEMA && row.properties().isEmpty());
            page = PageRequest.of(0, compact ? TableRepository.SEARCH_PAGE_ROWS : BATCH);
        }
    }

    private void collectPage(String catalog, List<TableRepository.SearchRow> rows,
                             Predicate<TableRepository.SearchRow> needsSchema,
                             Predicate<TableRepository.SearchRow> visible, Consumer<TableRepository.SearchRow> collect) {
        var refs = new ArrayList<Pending>();
        for (var row : rows) {
            if (!needsSchema.test(row)) continue;
            if (!row.deferred()) collect.accept(row);
            else refs.add(new Pending(catalog, row.databaseId(), row.id(), row.schemaBytes(), visible));
        }
        if (!refs.isEmpty()) loadBatches(catalog, refs, visible, collect);
    }

    private void loadBatches(String catalog, List<Pending> refs, Predicate<TableRepository.SearchRow> visible,
                             Consumer<TableRepository.SearchRow> collect) {
        var ids = new ArrayList<String>();
        long largest = 0;
        for (var row : refs) {
            // 同一条 SQL 使用同一个单行上限。最大行乘以行数不超预算，单张超限表独读。
            if (!ids.isEmpty() && Math.max(largest, row.bytes()) > TableRepository.SEARCH_BATCH_BYTES / (ids.size() + 1)) {
                loadSchemas(catalog, List.copyOf(ids), visible, collect);
                ids.clear();
                largest = 0;
            }
            ids.add(row.id());
            largest = Math.max(largest, row.bytes());
        }
        if (!ids.isEmpty()) loadSchemas(catalog, ids, visible, collect);
    }

    private void loadSchemas(String catalog, List<String> ids, Predicate<TableRepository.SearchRow> visible,
                             Consumer<TableRepository.SearchRow> collect) {
        long limit = ids.size() == 1 ? Integer.MAX_VALUE : TableRepository.SEARCH_BATCH_BYTES / ids.size();
        for (var row : tables.searchByIds(catalog, ids, limit)) {
            if (!visible.test(row)) continue;
            if (row.deferred()) {
                // READ COMMITTED 下两次查询间可能扩列。SQL 再次限长，变大的行单独重读一次。
                if (ids.size() == 1) throw new IllegalStateException("Schema still deferred after single read");
                loadSchemas(catalog, List.of(row.id()), visible, collect);
            } else {
                collect.accept(row);
            }
        }
    }

    /** 先按唯一索引读取表名，再用原始名称取回可见表。数据库排序规则不能替代 Java 的权限判定。 */
    private void collectExplicit(String catalog, String id, String db, AuthorizationService.TableSelector selector,
                                 Consumer<List<TableRepository.SearchRow>> collect) {
        var page = PageRequest.of(0, 2048);
        String after = "";
        while (true) {
            var names = tables.searchNames(catalog, id, after, page);
            var allowed = names.stream().filter(name -> selector.test(db, name)).toList();
            for (int i = 0; i < allowed.size(); i += BATCH) {
                collect.accept(tables.searchNamedRows(catalog, id, allowed.subList(i, Math.min(i + BATCH, allowed.size()))));
            }
            if (names.size() < page.getPageSize()) return;
            after = names.get(names.size() - 1);
        }
    }

    private void columns(Query q, KeywordRank rank, Window matches, Asset asset, DataPolicyService.SearchPolicies scope,
                         List<ColumnTagEntity> labels, boolean showTags, InlineColumns inline) {
        var table = asset.row().table();
        var visible = new HashSet<String>();
        try {
            var schema = schemas.searchSchema(table);
            var policy = scope.preview(asset.database(), table, schema, TagMaskExpander.loaded(labels, schema));
            for (var col : inline.read(table.getSchemaDoc(), schema)) {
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

    private record Asset(CatalogEntity catalog, String database, TableRepository.SearchRow row) {
        String path(KeywordRank rank, Kind kind, String column) {
            String path = null;
            if (kind != Kind.TAG && rank.qualified()) {
                path = catalog.getPrefix() + "." + database + "." + row.name();
                if (!ColumnRefs.isTableLevel(column)) path += "." + column;
            }
            return path;
        }

        void add(Window matches, KeywordRank rank, Kind kind, String name, String column, String text) {
            int score = rank.score(name, path(rank, kind, column), text);
            if (score > 0) {
                matches.add(new Ranked(score, new Hit(kind, name, text, row.owner(), catalog.getPrefix(),
                        catalog.getCatalogFormat(), database, row.name(), column), null));
            }
        }
    }
}
