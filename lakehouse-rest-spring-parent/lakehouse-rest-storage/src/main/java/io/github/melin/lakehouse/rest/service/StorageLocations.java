package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.entity.DatabaseEntity;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.Paths;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 三种协议共用同一个物理目录空间。分配目录与回收目录必须使用相同的事务锁。 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class StorageLocations {
    private final JdbcTemplate jdbc;
    private final RestServerProperties properties;

    static String canonical(String raw) {
        return canonical(raw, null);
    }

    // 只在单次扫描内复用尚不存在的父目录。已有目录中的每个叶子仍须独立解析符号链接。
    private static final class Scan {
        private final Map<File, String> parents = new HashMap<>();

        String resolve(File file) throws IOException {
            File parent = file.getParentFile();
            if (parent != null) {
                String missing = parents.get(parent);
                if (missing == null && parents.size() < 4096) {
                    missing = Files.notExists(parent.toPath(), LinkOption.NOFOLLOW_LINKS)
                            ? parent.getCanonicalPath() : "";
                    parents.put(parent, missing);
                }
                if (missing != null && !missing.isEmpty()) return new File(missing, file.getName()).getPath();
            }
            return file.getCanonicalPath();
        }
    }

    private static String canonical(String raw, Scan scan) {
        try {
            if (raw == null || raw.isBlank() || !raw.equals(raw.strip())) throw new IllegalArgumentException();
            URI uri = URI.create(raw.replace(" ", "%20"));
            String path = uri.getPath();
            if (path == null || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || path.contains("\\") || path.contains("%") || path.chars().anyMatch(Character::isISOControl)
                    || Arrays.stream(path.split("/")).anyMatch(p -> p.equals(".") || p.equals(".."))) {
                throw new IllegalArgumentException();
            }
            if (uri.getScheme() == null || "file".equalsIgnoreCase(uri.getScheme())) {
                if (uri.getAuthority() != null || !path.startsWith("/")) throw new IllegalArgumentException();
                File file = new File(path);
                return "file://" + Paths.trimTrailingSlash(scan == null ? file.getCanonicalPath() : scan.resolve(file));
            }
            String scheme = switch (uri.getScheme().toLowerCase(Locale.ROOT)) {
                case "s3a", "s3n" -> "s3";
                case "abfss" -> "abfs";
                default -> uri.getScheme().toLowerCase(Locale.ROOT);
            };
            String authority = uri.getRawAuthority();
            if (authority == null && !"hdfs".equals(scheme) || authority != null && authority.contains("%")
                    || uri.getRawUserInfo() != null && !List.of("abfs", "wasb", "wasbs").contains(scheme)) {
                throw new IllegalArgumentException();
            }
            return scheme + "://" + (authority == null ? "" : authority.toLowerCase(Locale.ROOT))
                    + Paths.trimTrailingSlash(path.replaceAll("/+", "/"));
        } catch (IllegalArgumentException | IOException invalid) {
            throw ApiException.badRequest("Invalid storage location");
        }
    }

    private static boolean within(String path, String root) {
        return path.equals(root) || path.startsWith(root + "/");
    }

    public static void disjoint(String first, String second) {
        String a = canonical(first);
        String b = canonical(second);
        if (within(a, b) || within(b, a)) throw ApiException.conflict("Storage location already in use");
    }

    public void check(CatalogEntity catalog, String raw) {
        String path = canonical(raw);
        var roots = catalog.getAllowedLocations();
        if (roots != null && !roots.isEmpty() && roots.stream().map(StorageLocations::canonical)
                .noneMatch(root -> within(path, root))) {
            throw ApiException.badRequest("location is outside the allowed locations of this catalog");
        }
        RequestContext.managedRealm().ifPresent(realm -> RealmStorageBoundary.requireOwned(
                properties.getCredential().getRealmRoots(), realm, raw));
    }

    public void child(CatalogEntity catalog, String root, String raw) {
        check(catalog, raw);
        requireChild(root, raw);
    }

    /** 读取清单中后续解析出的路径前，重新验证实际物理位置。 */
    public static void requireChild(String root, String raw) {
        if (!canonical(raw).startsWith(canonical(root) + "/")) {
            throw ApiException.badRequest("Expected a location below the table root");
        }
    }

    public void iceberg(CatalogEntity catalog, String id, String previous, String root, Map<String, String> options) {
        check(catalog, root);
        for (String key : List.of("write.data.path", "write.metadata.path", "write.object-storage.path",
                "write.folder-storage.path")) {
            if (options.containsKey(key)) child(catalog, root, options.get(key));
        }
        if (!root.equals(previous)) allocate(catalog, id, root);
    }

    public static String effectiveRoot(DatabaseEntity db) {
        return db.getOptions() == null ? db.getLocation() : db.getOptions().getOrDefault("location", db.getLocation());
    }

    /** 属性更新不能迁移命名空间，包括删除自定义位置回退到默认目录。 */
    public static void requireStableRoot(DatabaseEntity db, Map<String, String> options) {
        String next = options.getOrDefault("location", db.getLocation());
        if (next == null || !next.equals(effectiveRoot(db))) {
            throw ApiException.badRequest("Namespace location cannot be changed");
        }
    }

    public static String defaultLocation(DatabaseEntity db, String name, String fallback) {
        if (db.getOptions() == null || !db.getOptions().containsKey("location")) return fallback;
        String root = effectiveRoot(db);
        canonical(root);
        String path = Paths.trimTrailingSlash(root) + "/" + name;
        requireChild(root, path);
        return path;
    }

    public void namespace(CatalogEntity catalog, DatabaseEntity db) {
        String path = effectiveRoot(db);
        check(catalog, path);
        check(catalog, db.getLocation());
        String target = canonical(path);
        String fallback = canonical(db.getLocation());
        lock(catalog, List.of(target, fallback), false);
        checkOwners(null, target, true);
        if (!target.equals(fallback)) checkOwners(null, fallback, true);
        jdbc.query("select id, location_value, options_json from lakehouse_database", rs -> {
            if (!rs.getString(1).equals(db.getId())) {
                String other = namespacePath(rs.getString(2), rs.getString(3));
                if (other != null && target.equals(canonical(other))) {
                    throw ApiException.conflict("Namespace location already in use");
                }
            }
        });
    }

    private static String namespacePath(String fallback, String options) {
        if (options == null || options.isBlank()) return fallback;
        var location = Json.readTree(options).get("location");
        return location == null ? fallback : location.asString();
    }

    public void allocate(CatalogEntity catalog, String id, String raw) {
        check(catalog, raw);
        String path = canonical(raw);
        if (path.indexOf('/', path.indexOf("://") + 3) < 0) throw ApiException.badRequest("Invalid table root");
        lock(catalog, List.of(path), true);
        var scan = new Scan();
        jdbc.query("select location_value, options_json from lakehouse_database", rs -> {
            protect(scan, path, rs.getString(1));
            if (rs.getString(2) != null) protect(scan, path, namespacePath(null, rs.getString(2)));
        });
        checkOwners(id, path, false);
    }

    public PurgeQueue.Task purgeTask(CatalogEntity catalog, String id, String raw) {
        child(catalog, catalog.getWarehouse(), raw);
        allocate(catalog, id, raw);
        return new PurgeQueue.Task(catalog.getId(), id, raw, canonical(raw), catalog.getEntityVersion());
    }

    private static void protect(Scan scan, String path, String root) {
        if (root != null && !root.isBlank() && within(canonical(root, scan), path)) {
            throw ApiException.badRequest("Cannot claim a warehouse or namespace root");
        }
    }

    // 发生父子路径竞争时，两方都命中父路径所属的授权根。无边界的旧目录保守参与锁定。
    // 先读根投影，再按主键加锁并核对版本。锁后仍扫描全量引用，避免遗漏改过仓库的旧表。
    private void lock(CatalogEntity catalog, List<String> paths, boolean object) {
        Map<String, Integer> versions = new HashMap<>();
        var scan = new Scan();
        jdbc.query("select id, entity_version, warehouse, allowed_locations_json from lakehouse_catalog", rs -> {
            String id = rs.getString(1);
            String warehouse = rs.getString(3);
            if (object) protect(scan, paths.get(0), warehouse);
            String allowed = rs.getString(4);
            var roots = allowed == null || allowed.isBlank() ? null : Json.readTree(allowed);
            boolean overlaps = id.equals(catalog.getId()) || roots == null || !roots.isArray() || roots.isEmpty();
            if (!overlaps) {
                for (var node : roots) {
                    String root = canonical(node.asString(), scan);
                    if (paths.stream().anyMatch(p -> within(p, root) || within(root, p))) {
                        overlaps = true;
                        break;
                    }
                }
            }
            if (overlaps) {
                versions.put(id, rs.getInt(2));
            }
        });
        if (!Integer.valueOf(catalog.getEntityVersion()).equals(versions.get(catalog.getId()))) {
            throw ApiException.conflict("Catalog storage changed during location allocation");
        }
        var ids = new ArrayList<>(versions.keySet());
        Collections.sort(ids);
        // 共享根很多时分段取锁，避免超过 JDBC 参数数量上限。
        for (int start = 0; start < ids.size(); start += 256) {
            lockBatch(ids.subList(start, Math.min(start + 256, ids.size())), versions);
        }
        if (!versions.isEmpty()) throw ApiException.conflict("Catalog removed during location allocation");
    }

    private void lockBatch(List<String> ids, Map<String, Integer> versions) {
        String params = String.join(",", Collections.nCopies(ids.size(), "?"));
        jdbc.query("select id, entity_version from lakehouse_catalog where id in (" + params
                + ") order by id for update", rs -> {
            if (!Integer.valueOf(rs.getInt(2)).equals(versions.remove(rs.getString(1)))) {
                throw ApiException.conflict("Catalog storage changed during location allocation");
            }
        }, ids.toArray());
    }

    private void checkOwners(String id, String target, boolean namespace) {
        var scan = new Scan();
        jdbc.query("select id, path_value, metadata_location from lakehouse_table where path_value is not null", rs -> {
            if (!rs.getString(1).equals(id)) {
                compare(scan, target, rs.getString(2), namespace);
                if (rs.getString(3) != null) compare(scan, target, rs.getString(3), namespace);
            }
        });
        jdbc.query("select id, view_schema_doc, metadata_location from lakehouse_view where metadata_location is not null", rs -> {
            if (!rs.getString(1).equals(id)) {
                compare(scan, target, Json.readTree(rs.getString(2)).get("location").asString(), namespace);
                compare(scan, target, rs.getString(3), namespace);
            }
        });
        jdbc.query("select payload from lakehouse_side_effect_outbox where type='TABLE_PURGE' and status <> 'CONFIRMED'", rs -> {
            compare(scan, target, Json.read(rs.getString(1), PurgeQueue.Task.class).path(), false);
        });
    }

    private static void compare(Scan scan, String target, String owner, boolean namespace) {
        String path = canonical(owner, scan);
        if (within(target, path) || (!namespace && within(path, target))) {
            throw ApiException.conflict("Storage location already in use");
        }
    }
}
