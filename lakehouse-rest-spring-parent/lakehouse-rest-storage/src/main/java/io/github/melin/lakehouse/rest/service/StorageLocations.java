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
import java.util.Arrays;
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
                return "file://" + Paths.trimTrailingSlash(new File(path).getCanonicalPath());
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

    public void namespace(CatalogEntity catalog, DatabaseEntity db) {
        String custom = db.getOptions() == null ? null : db.getOptions().get("location");
        String path = custom == null ? db.getLocation() : custom;
        check(catalog, path);
        check(catalog, db.getLocation());
        lock(catalog);
        checkOwners(null, path, true);
        if (custom != null) checkOwners(null, db.getLocation(), true);
        jdbc.query("select id, location_value, options_json from lakehouse_database", rs -> {
            if (!rs.getString(1).equals(db.getId())) {
                String other = namespacePath(rs.getString(2), rs.getString(3));
                if (other != null && canonical(path).equals(canonical(other))) {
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
        lock(catalog);
        jdbc.query("select warehouse from lakehouse_catalog where warehouse is not null", rs -> {
            protect(path, rs.getString(1));
        });
        jdbc.query("select location_value, options_json from lakehouse_database", rs -> {
            protect(path, rs.getString(1));
            protect(path, namespacePath(rs.getString(1), rs.getString(2)));
        });
        checkOwners(id, raw, false);
    }

    public PurgeQueue.Task purgeTask(CatalogEntity catalog, String id, String raw) {
        child(catalog, catalog.getWarehouse(), raw);
        allocate(catalog, id, raw);
        return new PurgeQueue.Task(catalog.getId(), id, raw, canonical(raw), catalog.getEntityVersion());
    }

    private void protect(String path, String root) {
        if (root != null && !root.isBlank() && within(canonical(root), path)) {
            throw ApiException.badRequest("Cannot claim a warehouse or namespace root");
        }
    }

    private void lock(CatalogEntity catalog) {
        // 不同目录可共享仓库，锁顺序固定。加锁后重新检查管理面是否刚切换存储。
        jdbc.query("select id, entity_version from lakehouse_catalog order by id for update", rs -> {
            if (catalog.getId().equals(rs.getString(1)) && catalog.getEntityVersion() != rs.getInt(2)) {
                throw ApiException.conflict("Catalog storage changed during location allocation");
            }
        });
    }

    private void checkOwners(String id, String raw, boolean namespace) {
        jdbc.query("select id, path_value, metadata_location from lakehouse_table where path_value is not null", rs -> {
            if (!rs.getString(1).equals(id)) {
                compare(raw, rs.getString(2), namespace);
                if (rs.getString(3) != null) compare(raw, rs.getString(3), namespace);
            }
        });
        jdbc.query("select id, view_schema_doc, metadata_location from lakehouse_view where metadata_location is not null", rs -> {
            if (!rs.getString(1).equals(id)) {
                compare(raw, Json.readTree(rs.getString(2)).get("location").asString(), namespace);
                compare(raw, rs.getString(3), namespace);
            }
        });
        jdbc.query("select payload from lakehouse_side_effect_outbox where type='TABLE_PURGE' and status <> 'CONFIRMED'", rs -> {
            disjoint(raw, Json.read(rs.getString(1), PurgeQueue.Task.class).path());
        });
    }

    private static void compare(String raw, String owner, boolean namespace) {
        if (!namespace || within(canonical(raw), canonical(owner))) disjoint(raw, owner);
    }
}
