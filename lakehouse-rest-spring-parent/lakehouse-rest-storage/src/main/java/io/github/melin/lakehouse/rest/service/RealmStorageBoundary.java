package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RealmContext;
import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.dto.ManagementEnums.StorageType;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.VendedStorageCredential;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 单域部署共享同一份根目录分配清单，归属只取服务端实例与域，不接受客户端指定。 */
public final class RealmStorageBoundary {
    /** 清理和扫描不能只信任目录中的逻辑表名，必须核对当前物理根。 */
    public static void requireOwned(Map<String, List<String>> allocations, RealmContext realm, String raw) {
        String path = canonical(raw);
        String owner = realm.instanceId() + "-" + realm.realmId();
        var boundary = new RealmStorageBoundary(allocations);
        if (boundary.roots.stream().noneMatch(r -> owner.equals(r.owner())
                && !path.equals(r.path()) && under(path, r.path()))) {
            throw denied();
        }
    }

    private record Root(String owner, String path) {}
    private final List<Root> roots = new ArrayList<>();

    RealmStorageBoundary(Map<String, List<String>> allocations) {
        allocations.forEach((owner, locations) -> {
            if (!owner.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}-[1-9][0-9]*")
                    || locations == null || locations.isEmpty()) {
                throw new IllegalArgumentException("Missing realm storage allocation");
            }
            for (String location : locations) {
                String path = canonical(location);
                for (Root root : roots) {
                    if (!owner.equals(root.owner()) && (under(path, root.path()) || under(root.path(), path))) {
                        throw new IllegalArgumentException("Overlapping realm storage roots");
                    }
                }
                roots.add(new Root(owner, path));
            }
        });
    }

    private static boolean under(String path, String root) {
        return path.equals(root) || path.startsWith(root + "/");
    }

    // 不解码后再签原始路径。拒绝二次编码、策略变量、通配符和有歧义的目录段。
    private static String canonical(String raw) {
        if (raw == null || raw.contains("%") || raw.contains("*") || raw.contains("$")) {
            throw denied();
        }
        URI uri;
        try {
            uri = URI.create(raw);
        } catch (IllegalArgumentException malformed) {
            throw denied();
        }
        String authority = uri.getRawAuthority();
        String path = uri.getRawPath();
        // 仅允许显式分配的本机绝对目录。解析已有符号链接，拒绝目录穿越和文件系统根。
        if ("file".equals(uri.getScheme())) {
            if (authority != null || path == null || !path.startsWith("/") || path.contains("//")
                    || !uri.normalize().equals(uri) || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw denied();
            }
            try {
                var resolved = new java.io.File(uri).getCanonicalFile();
                if (resolved.getParentFile() == null) {
                    throw denied();
                }
                return "file://" + resolved.getPath();
            } catch (java.io.IOException | IllegalArgumentException invalid) {
                throw denied();
            }
        }
        if (authority == null || uri.getScheme() == null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || path == null || path.contains("//")
                || !authority.matches("[a-z0-9._-]+(@[a-z0-9.-]+)?")) {
            throw denied();
        }
        String scheme = switch (uri.getScheme().toLowerCase(Locale.ROOT)) {
            case "s3a", "s3", "s3n" -> "s3";
            case "oss" -> "oss";
            case "obs" -> "obs";
            case "cosn" -> "cosn";
            case "gs" -> "gs";
            case "abfs", "abfss" -> "abfs";
            default -> throw denied();
        };
        if (scheme.equals("abfs")) {
            AzureLocation azure = AzureLocation.parse(raw);
            if (azure == null || !azure.directory()) {
                throw denied();
            }
        } else if (authority.contains("@")) {
            throw denied();
        }
        for (String segment : path.split("/")) {
            if (segment.equals(".") || segment.equals("..")) {
                throw denied();
            }
        }
        if (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return scheme + "://" + authority + path;
    }

    void requireAllowed(CredentialContext context, RealmContext local) {
        if (io.github.melin.lakehouse.rest.support.StorageAuthentication.workload(context.storage())) {
            // 单实例没有 realm-roots 时也必须检查实际签发路径，不只检查目录声明。
            var locations = context.storage().allowedLocations().stream().map(RealmStorageBoundary::canonical).toList();
            if (context.storage().storageType() == StorageType.AZURE && (context.scopePaths().size() != 1
                    || !context.scopePaths().get(0).startsWith("abfss://"))) {
                throw denied();
            }
            if (context.scopePaths().isEmpty() || context.scopePaths().stream().map(RealmStorageBoundary::canonical)
                    .anyMatch(path -> locations.stream().noneMatch(root -> under(path, root)))) {
                throw denied();
            }
        }
        RealmContext realm = RequestContext.boundRealm().orElse(local);
        if (roots.isEmpty()) {
            if (realm != null && realm.managed()) {
                throw denied();
            }
            if (RequestContext.roleScope() == null) {
                return;
            }
        }
        if (realm == null || local != null && (!local.instanceId().equals(realm.instanceId())
                || local.realmId() != realm.realmId())) {
            throw denied();
        }
        var scope = RequestContext.roleScope();
        if (scope != null && (!realm.instanceId().toString().equals(scope.instanceId())
                || realm.realmId() != scope.realmId() || realm.realmRevision() != scope.realmRevision())) {
            throw denied();
        }
        String owner = realm.instanceId() + "-" + realm.realmId();
        var allowed = context.storage().allowedLocations();
        if (allowed == null || allowed.isEmpty() || context.scopePaths().isEmpty()) {
            throw denied();
        }
        var aws = context.aws();
        if (aws != null && (Boolean.TRUE.equals(aws.noInlinePolicy()) || Boolean.TRUE.equals(aws.stsUnavailable())
                || aws.roleArn() == null || aws.roleArn().isBlank()
                || (!io.github.melin.lakehouse.rest.support.StorageAuthentication.workload(aws)
                    && (aws.accessKeyId() == null || aws.accessKeyId().isBlank()
                        || aws.secretAccessKey() == null || aws.secretAccessKey().isBlank())))) {
            throw denied();
        }
        String scheme = switch (context.storage().storageType()) {
            case FILE -> {
                if (!realm.managed() || roots.isEmpty() || scope != null) {
                    throw denied();
                }
                yield "file";
            }
            case S3 -> "s3";
            case OSS -> "oss";
            case COS -> {
                if (!"CAM_ROLE".equals(context.storage().authMethod())) throw denied();
                yield "cosn";
            }
            case OBS -> {
                if (!"OBS_AGENCY".equals(context.storage().authMethod())) throw denied();
                yield "obs";
            }
            case GCS -> {
                if (!io.github.melin.lakehouse.rest.support.StorageAuthentication.workload(context.storage())) throw denied();
                yield "gs";
            }
            case AZURE -> "abfs";
            default -> throw denied();
        };
        var normalized = allowed.stream().map(RealmStorageBoundary::canonical).toList();
        for (String root : normalized) {
            if (!root.startsWith(scheme + "://") || !roots.isEmpty() && roots.stream()
                    .noneMatch(r -> owner.equals(r.owner()) && under(root, r.path()))) {
                throw denied();
            }
        }
        // Azure 多目录可能被归并为共同父目录，扩大授权范围。
        if (context.storage().storageType() == StorageType.AZURE && context.scopePaths().size() != 1) {
            throw denied();
        }
        for (String raw : context.scopePaths()) {
            String path = canonical(raw);
            if (URI.create(path).getPath().isEmpty() || normalized.stream().noneMatch(root -> under(path, root))) {
                throw denied();
            }
        }
    }

    // STS 会按服务端时钟计算到期时刻。预留往返时间，低于云端下限时不能向上取整。
    static long lifetime(long requested, long minimum) {
        if (RequestContext.roleScope() == null) {
            return requested;
        }
        long remaining = (RequestContext.credentialDeadlineMillis() - RequestContext.now()) / 1000 - 5;
        if (remaining < minimum) {
            throw denied();
        }
        return Math.min(remaining, Math.max(requested, minimum));
    }

    void requireResult(VendedStorageCredential credential) {
        if (credential.storageType() == StorageType.FILE && credential.token().isEmpty()
                && VendedStorageCredential.SOURCE_FILESYSTEM.equals(credential.source())) {
            return;
        }
        if (!roots.isEmpty() && !credential.shortLived()) {
            throw denied();
        }
        checkResult(credential);
    }

    static void checkResult(VendedStorageCredential credential) {
        if (RequestContext.roleScope() != null && (!credential.shortLived()
                || credential.expireTimeInMs() <= RequestContext.now()
                || credential.expireTimeInMs() > RequestContext.credentialDeadlineMillis())) {
            throw denied();
        }
    }

    private static ApiException denied() {
        return ApiException.forbidden("Storage credentials exceed the authorized location or lifetime");
    }
}
