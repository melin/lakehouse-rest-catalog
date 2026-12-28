package io.github.melin.lakehouse.rest.support;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.config.RestServerProperties.Authentication;
import io.github.melin.lakehouse.rest.dto.StorageDtos.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 能力列表与提交校验共用，角色授权清单不会随能力接口发给浏览器。 */
public final class StorageAuthentication {
    private StorageAuthentication() {}

    public record Method(String storageType, String authMethod, List<String> credentialSources,
                         List<String> requiredFields, boolean enabled, String reason) {}
    public record Capabilities(List<Method> methods, String workloadProvider, String ossWorkloadProvider,
                               boolean customEndpoints, boolean requireSessionPolicy) {}

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }

    public static boolean workload(StorageConfigInfo c) {
        return "CAM_ROLE".equals(c.authMethod()) || "OBS_AGENCY".equals(c.authMethod())
                || "WORKLOAD_IDENTITY".equals(c.credentialSource())
                || "WORKLOAD_IDENTITY".equals(c.authMethod()) || "MANAGED_IDENTITY".equals(c.authMethod());
    }

    private static String role(StorageConfigInfo c) {
        if (c instanceof AwsStorageConfigInfo s) return s.roleArn();
        if (c instanceof AliyunOssStorageConfigInfo o) return o.roleArn();
        return null;
    }

    public static boolean sameIdentity(StorageConfigInfo a, StorageConfigInfo b) {
        return Objects.equals(a.storageVendor(), b.storageVendor())
                && Objects.equals(a.authMethod(), b.authMethod())
                && Objects.equals(a.credentialSource(), b.credentialSource())
                && present(role(a)) == present(role(b));
    }

    public static void rejectUnsignedRole(StorageConfigInfo c) {
        if (workload(c) || present(role(c)) || "ASSUME_ROLE".equals(c.authMethod())
                || "SERVICE_ACCOUNT".equals(c.authMethod()) || "SERVICE_PRINCIPAL".equals(c.authMethod())) {
            throw new ApiException(503, null, null, "Credential issuer unavailable; refusing credential fallback");
        }
    }

    private static List<String> allowedRoles(Authentication rules) {
        var realm = RequestContext.boundRealm().orElse(null);
        // 默认域同样经过请求过滤器。只有单域、未配置分域映射时允许使用部署清单。
        if (rules.getTenantRoles().isEmpty() && (realm == null || !realm.managed())) {
            return List.copyOf(rules.getRoleLocations().keySet());
        }
        if (realm == null) return List.of();
        return rules.getTenantRoles().getOrDefault(realm.instanceId() + "-" + realm.realmId(), List.of());
    }

    public static Capabilities capabilities(RestServerProperties p) {
        var rules = p.getStorage().getAuthentication();
        var configured = p.getCredential().getProviders();
        var providers = configured == null ? List.<String>of()
                : configured.stream().filter(Objects::nonNull).map(String::trim).toList();
        boolean key = present(p.getStorage().getCredentialSecretKey());
        boolean allow = rules.isAllowWorkloadIdentity() && !p.getCredential().isRequireCatalogSigner();
        var grants = allowedRoles(rules).stream().filter(id ->
                !rules.getRoleLocations().getOrDefault(id, List.of()).isEmpty()).toList();
        boolean oss = allow && List.of("ACK_RRSA", "ECS_RAM").contains(rules.getOssWorkloadProvider())
                && grants.stream().anyMatch(id -> id.startsWith("acs:ram::"));
        boolean platform = allow
                && List.of("IRSA", "EKS_POD_IDENTITY", "EC2").contains(rules.getWorkloadProvider())
                && grants.stream().anyMatch(id -> id.startsWith("arn:aws"));
        var methods = new ArrayList<Method>();
        for (String type : List.of("S3", "OSS", "OBS", "COS")) {
            methods.add(new Method(type, "ACCESS_KEY", List.of(), List.of("accessKeyId", "secretAccessKey"),
                    key && rules.isAllowStaticCredentials(), key ? "管理员已禁止下发长期密钥" : "未配置凭据加密主密钥"));
        }
        for (String type : List.of("S3", "OSS")) {
            var sources = new ArrayList<String>();
            if (key) sources.add("ACCESS_KEY");
            if (type.equals("S3") ? platform : oss) sources.add("WORKLOAD_IDENTITY");
            String provider = type.equals("S3") ? "s3-token" : "oss-sts";
            methods.add(new Method(type, "ASSUME_ROLE", sources, List.of("roleArn", "credentialSource"),
                    providers.contains(provider) && !sources.isEmpty(),
                    sources.isEmpty() ? "没有可用的签名身份" : "未启用 " + provider));
        }
        methods.add(new Method("AZURE", "SERVICE_PRINCIPAL", List.of(),
                List.of("tenantId", "clientId", "clientSecret"), key && providers.contains("azure-sas"),
                "需要凭据加密主密钥和 Azure SAS 签发服务"));
        methods.add(new Method("GCS", "SERVICE_ACCOUNT", List.of(), List.of("serviceAccountJson"),
                key && providers.contains("gcs-downscope"), "需要凭据加密主密钥和 GCS 签发服务"));
        methods.add(new Method("AZURE", "MANAGED_IDENTITY", List.of(), List.of(),
                allow && rules.isAzureManagedIdentity() && providers.contains("azure-sas")
                        && grants.contains("AZURE_MANAGED_IDENTITY"),
                "需开启托管身份、Azure SAS 并授权目录前缀"));
        methods.add(new Method("GCS", "WORKLOAD_IDENTITY", List.of(), List.of(),
                allow && rules.isGkeWorkloadIdentity() && providers.contains("gcs-downscope")
                        && grants.contains("GKE_WORKLOAD_IDENTITY"),
                "需开启 GKE 工作负载身份、GCS 限权签发并授权目录前缀"));
        String camReason = !allow ? "未开启平台身份" : !providers.contains("cos-cam") ? "未启用 cos-cam 签发器"
                : !cosAvailable() ? "服务端未安装支持临时令牌的腾讯云 COSN 插件"
                : !sourceReady(rules.getCosCamCredentialsFile()) ? "部署未提供可读的腾讯云临时身份文件"
                : grants.stream().noneMatch(StorageAuthentication::camRole) ? "当前域没有 CAM 角色授权" : "";
        methods.add(new Method("COS", "CAM_ROLE", List.of(), List.of("roleArn"), camReason.isEmpty(), camReason));
        String obsReason = !allow ? "未开启平台身份" : !providers.contains("obs-agency") ? "未启用 obs-agency 签发器"
                : !obsAvailable() ? "服务端未安装 OBS 插件"
                : !sourceReady(rules.getObsIamTokenFile()) ? "部署未提供可读的 IAM 令牌文件"
                : grants.stream().noneMatch(id -> id.startsWith("obs:")) ? "当前域没有 OBS 委托授权" : "";
        methods.add(new Method("OBS", "OBS_AGENCY", List.of(), List.of("domainId", "agencyName"),
                obsReason.isEmpty(), obsReason));
        methods.add(new Method("FILE", "NONE", List.of(), List.of(), true, ""));
        if ("noop".equalsIgnoreCase(p.getCredentialManager().getType())) {
            methods.replaceAll(m -> "FILE".equals(m.storageType()) ? m :
                    new Method(m.storageType(), m.authMethod(), List.of(), m.requiredFields(), false, "凭据下发已关闭"));
        }
        methods.replaceAll(m -> m.enabled()
                ? new Method(m.storageType(), m.authMethod(), m.credentialSources(), m.requiredFields(), true, "")
                : m);
        return new Capabilities(methods, platform ? rules.getWorkloadProvider() : null,
                oss ? rules.getOssWorkloadProvider() : null, rules.isAllowCustomEndpoint(), rules.isRequireSessionPolicy());
    }

    private static boolean sourceReady(String value) {
        if (!present(value)) return false;
        try {
            var file = java.nio.file.Path.of(value);
            return file.isAbsolute() && java.nio.file.Files.isRegularFile(file) && java.nio.file.Files.isReadable(file);
        } catch (java.nio.file.InvalidPathException invalid) {
            return false;
        }
    }

    private static boolean camRole(String arn) {
        return present(arn) && arn.matches("qcs::cam::uin/[0-9]+:role(Name/[A-Za-z0-9_+=,.@-]{1,128}|/[0-9]+)");
    }

    public static final String COS_IMPL = "org.apache.hadoop.fs.CosNFileSystem";
    public static final String COS_PROVIDER = "org.apache.hadoop.fs.auth.SessionTokenCredentialProvider";
    public static final String COS_TOKEN = "fs.cosn.userinfo.sessionToken";

    public static boolean cosAvailable() {
        try {
            var loader = StorageAuthentication.class.getClassLoader();
            Class.forName(COS_IMPL, false, loader);
            Class.forName(COS_PROVIDER, false, loader);
            return COS_TOKEN.equals(Class.forName("org.apache.hadoop.fs.CosNConfigKeys", true, loader)
                    .getField("COSN_USERINFO_SESSION_TOKEN").get(null));
        } catch (ReflectiveOperationException | LinkageError missing) {
            return false;
        }
    }

    public static boolean obsAvailable() {
        try {
            var loader = StorageAuthentication.class.getClassLoader();
            Class.forName("org.apache.hadoop.fs.obs.OBSFileSystem", false, loader);
            Class.forName("com.obs.services.ObsClient", false, loader);
            return true;
        } catch (ClassNotFoundException | LinkageError missing) {
            return false;
        }
    }

    /** 旧协议不能用省略标识来改写已升级的配置或注入新的签名端点。 */
    public static void checkDraft(StorageConfigInfo c, StorageConfigInfo existing, RestServerProperties p) {
        if (existing != null && existing.authMethod() != null) {
            require(c.authMethod() != null, "Missing authMethod");
        }
        if (c.authMethod() == null) {
            var rules = p.getStorage().getAuthentication();
            if (c instanceof AwsStorageConfigInfo a) {
                require(!present(a.roleArn()) || !Boolean.TRUE.equals(a.stsUnavailable()), "Conflicting S3 role");
                require(!Boolean.TRUE.equals(a.noInlinePolicy()) || !rules.isRequireSessionPolicy(), "Session policy is mandatory");
            } else if (c instanceof AliyunOssStorageConfigInfo o) {
                require(!present(o.roleArn()) || !Boolean.TRUE.equals(o.stsUnavailable()), "Conflicting OSS role");
            } else if (c instanceof AzureStorageConfigInfo a) {
                require(!present(a.authority()) && !present(a.scope()), "Custom Azure authority or scope not allowed");
            }
            if (present(role(c))) {
                require(capabilities(p).methods().stream().anyMatch(m -> m.enabled()
                        && m.storageType().equals(c.storageType().name()) && m.authMethod().equals("ASSUME_ROLE")),
                        "Role issuer unavailable");
            }
        }
        check(c, p);
    }

    /** 旧目录同样受部署策略约束。缓存命中和只修改描述也不能跳过检查。 */
    public static void checkEndpoints(StorageConfigInfo c, RestServerProperties p) {
        StorageConfigs.requireEndpoints(c);
        var rules = p.getStorage().getAuthentication();
        if (c instanceof AwsStorageConfigInfo a) {
            if (present(a.endpoint()) && !a.endpoint().matches("https://s3([.][a-z0-9-]+)?[.]amazonaws[.]com([.]cn)?")) {
                custom(a.endpoint(), rules);
            }
            custom(a.endpointInternal(), rules);
            sts(a.stsEndpoint(), rules);
        } else if (c instanceof AliyunOssStorageConfigInfo o) {
            sts(o.stsEndpoint(), rules);
            if (present(o.endpoint())) cloud(o.endpoint(), "oss-[a-z0-9-]+[.]aliyuncs[.]com", rules);
        } else if (c instanceof HuaweiObsStorageConfigInfo o && present(o.endpoint())) {
            cloud(o.endpoint(), "obs[.][a-z0-9-]+[.]myhuaweicloud[.]com", rules);
        } else if (c instanceof TencentCosStorageConfigInfo o) {
            require(!Boolean.FALSE.equals(o.useHttps()) || rules.isAllowHttpEndpoint(), "HTTP not allowed");
            if (present(o.endpoint())) cloud(o.endpoint(), "cos[.][a-z0-9-]+[.]myqcloud[.]com", rules);
        }
    }

    private static void sts(String endpoint, Authentication rules) {
        if (!present(endpoint)) return;
        custom(endpoint, rules);
        require(rules.getAllowedStsEndpoints().contains(endpoint), "STS endpoint not authorized");
    }

    public static void check(StorageConfigInfo c, RestServerProperties p) {
        checkEndpoints(c, p);
        var rules = p.getStorage().getAuthentication();
        if (c instanceof TencentCosStorageConfigInfo cos && !"CAM_ROLE".equals(c.authMethod())) {
            require(cos.roleArn() == null, "Unexpected CAM role");
        }
        if (c instanceof HuaweiObsStorageConfigInfo obs && !"OBS_AGENCY".equals(c.authMethod())) {
            require(obs.domainId() == null && obs.agencyName() == null, "Unexpected OBS agency fields");
        }
        if (c.authMethod() == null && c.storageVendor() == null && c.credentialSource() == null) {
            // 兼容原有配置。管理员显式禁止长期密钥时，旧配置也不能直接转发。
            if (!rules.isAllowStaticCredentials() && StorageConfigs.hasCredentials(c)
                    && (c instanceof AwsStorageConfigInfo a && (!present(a.roleArn()) || Boolean.TRUE.equals(a.stsUnavailable()))
                    || c instanceof AliyunOssStorageConfigInfo o && (!present(o.roleArn()) || Boolean.TRUE.equals(o.stsUnavailable()))
                    || c instanceof HuaweiObsStorageConfigInfo || c instanceof TencentCosStorageConfigInfo)) {
                throw ApiException.forbidden("Static credential forwarding disabled");
            }
            return;
        }
        var option = capabilities(p).methods().stream().filter(m -> m.storageType().equals(c.storageType().name())
                && m.authMethod().equals(c.authMethod())).findFirst()
                .orElseThrow(() -> ApiException.badRequest("Unsupported authentication method"));
        require(option.enabled(), option.reason());
        boolean assume = "ASSUME_ROLE".equals(c.authMethod());
        require(assume == present(role(c)), "Role and authentication method disagree");
        require(assume ? present(c.credentialSource()) && option.credentialSources().contains(c.credentialSource())
                : c.credentialSource() == null, "Invalid signing identity");
        require(StorageConfigs.hasCredentials(c) == (!workload(c) && !"NONE".equals(c.authMethod())),
                "Missing or unexpected credentials");
        require(c.allowedLocations() != null && !c.allowedLocations().isEmpty(), "Missing storage locations");
        for (var path : c.allowedLocations()) {
            require(present(path), "Blank location");
            boolean valid = switch (c.storageType()) {
                case S3 -> path.matches("s3a?://[A-Za-z0-9._-]+(/[^?#]*)?");
                case GCS -> path.matches("gs://[A-Za-z0-9._-]+(/[^?#]*)?");
                case AZURE -> path.matches("(abfss?|wasbs)://[a-z0-9-]+@[a-z0-9]+[.](dfs|blob)[.]core[.]windows[.]net(/[^?#]*)?");
                case COS -> path.matches("cosn://[a-zA-Z0-9._-]+(/[^?#]*)?");
                case OBS -> path.matches("obs://[a-zA-Z0-9._-]+(/[^?#]*)?");
                case OSS -> path.matches("oss://[a-zA-Z0-9._-]+(/[^?#]*)?");
                case FILE -> path.startsWith("file:/") || path.startsWith("/");
            };
            require(valid, "Location does not match storage type");
        }
        if (c instanceof AwsStorageConfigInfo a) {
            require(present(a.storageVendor()) && Set.of("AWS","MINIO","CEPH","VAST","OTHER").contains(a.storageVendor()),
                    "Unknown S3 vendor");
            boolean aws = "AWS".equals(a.storageVendor());
            require(aws || !assume && present(a.endpoint()), "Compatible storage requires endpoint and access key");
            require(present(a.region()) && a.region().matches("[a-z0-9-]+"), "Invalid region");
            require(!Boolean.TRUE.equals(a.stsUnavailable()), "Unexpected stsUnavailable");
            require(assume || !present(a.externalId()) && !present(a.stsEndpoint()), "Unexpected role options");
            require(!Boolean.TRUE.equals(a.noInlinePolicy()) || assume && !rules.isRequireSessionPolicy()
                    && !workload(a), "Session policy is mandatory");
            String suffix = a.region().startsWith("cn-") ? ".amazonaws.com.cn" : ".amazonaws.com";
            String official = "https://s3." + a.region() + suffix;
            if (!aws || !official.equals(a.endpoint())) custom(a.endpoint(), rules);
            custom(a.endpointInternal(), rules);
            custom(a.stsEndpoint(), rules);
            if (workload(a)) {
                require(a.roleArn().matches("arn:aws(-cn|-us-gov)?:iam::[0-9]{12}:role/[A-Za-z0-9_+=,.@/-]+"),
                        "Invalid target role ARN");
                require(!present(a.stsEndpoint()) && !present(a.endpointInternal())
                        && (!present(a.endpoint()) || official.equals(a.endpoint())), "Platform requires AWS endpoints");
                var roots = rules.getRoleLocations().getOrDefault(a.roleArn(), List.of());
                require(allowedRoles(rules).contains(a.roleArn()), "Target role is not authorized");
                for (String location : a.allowedLocations()) {
                    require(location.matches("s3://[a-zA-Z0-9.-]+/[a-zA-Z0-9._/=-]+")
                            && !location.contains("..") && !location.contains("/./")
                            && roots.stream().anyMatch(root -> root.startsWith("s3://") && root.endsWith("/")
                            && (location + "/").startsWith(root)), "Unauthorized storage location");
                }
            }
        } else {
            require(c.storageType().name().equals(c.storageVendor()), "Storage vendor mismatch");
            if (workload(c)) checkPlatform(c, rules);
            if (c instanceof AliyunOssStorageConfigInfo o) {
                require(!Boolean.TRUE.equals(o.stsUnavailable()) && (assume || !present(o.stsEndpoint())), "Invalid OSS options");
                custom(o.stsEndpoint(), rules);
                cloud(o.endpoint(), "oss-[a-z0-9-]+[.]aliyuncs[.]com", rules);
            } else if (c instanceof HuaweiObsStorageConfigInfo o) {
                require(!Boolean.TRUE.equals(o.stsUnavailable()), "Unexpected stsUnavailable");
                cloud(o.endpoint(), "obs[.][a-z0-9-]+[.]myhuaweicloud[.]com", rules);
            } else if (c instanceof TencentCosStorageConfigInfo o) {
                require(!Boolean.TRUE.equals(o.stsUnavailable()), "Unexpected stsUnavailable");
                require(present(o.bucketRegion()) && (!Boolean.FALSE.equals(o.useHttps()) || rules.isAllowHttpEndpoint()),
                        "COS requires region and authorized transport");
                cloud(o.endpoint(), "cos[.][a-z0-9-]+[.]myqcloud[.]com", rules);
            } else if (c instanceof AzureStorageConfigInfo a) {
                require(!present(a.authority()) && !present(a.scope()), "Custom Azure authority or scope not allowed");
            }
        }
    }

    // 非 AWS 身份只向固定云端点换票。目录必须落在管理员为该身份分配的前缀内。
    private static void checkPlatform(StorageConfigInfo c, Authentication rules) {
        String grant;
        String location;
        if (c instanceof TencentCosStorageConfigInfo cos) {
            require(camRole(cos.roleArn()), "Invalid CAM role");
            require(present(cos.bucketRegion()) && cos.bucketRegion().matches("[a-z]+-[a-z0-9-]+")
                    && ("cos." + cos.bucketRegion() + ".myqcloud.com").equals(cos.endpoint())
                    && !Boolean.FALSE.equals(cos.useHttps()), "CAM requires the official regional HTTPS endpoint");
            require(c.allowedLocations().size() == 1, "CAM requires one directory");
            grant = cos.roleArn();
            location = "cosn://[a-z0-9][a-z0-9-]*-[0-9]+/";
        } else if (c instanceof HuaweiObsStorageConfigInfo obs) {
            require(present(obs.domainId()) && obs.domainId().matches("[a-f0-9]{32}")
                    && present(obs.agencyName()) && obs.agencyName().matches("[A-Za-z0-9_.-]{1,64}"),
                    "Invalid OBS delegating domain ID or agency name");
            require(present(obs.endpoint()) && obs.endpoint().matches("obs[.][a-z0-9-]+[.]myhuaweicloud[.]com"),
                    "OBS agency requires an official regional endpoint");
            require(c.allowedLocations().size() == 1, "OBS agency requires one directory");
            grant = "obs:" + obs.domainId() + ":" + obs.agencyName();
            location = "obs://[a-z0-9][a-z0-9-]{1,61}[a-z0-9]/";
        } else if (c instanceof AliyunOssStorageConfigInfo o) {
            require(o.roleArn().matches("acs:ram::[0-9]+:role/[a-zA-Z0-9.@_-]+"), "Invalid RAM role");
            require(!present(o.stsEndpoint()) && present(o.endpoint())
                    && o.endpoint().matches("oss-[a-z0-9-]+[.]aliyuncs[.]com"), "Platform requires OSS endpoints");
            grant = o.roleArn();
            location = "oss://[a-z0-9-]+/";
        } else if (c instanceof AzureStorageConfigInfo a) {
            require(!present(a.tenantId()) && !present(a.multiTenantAppName()) && !present(a.consentUrl())
                    && c.allowedLocations().size() == 1, "Managed identity requires one ADLS directory");
            grant = "AZURE_MANAGED_IDENTITY";
            location = "abfss://[a-z0-9-]+@[a-z0-9]+[.]dfs[.]core[.]windows[.]net/";
        } else if (c instanceof GcpStorageConfigInfo g) {
            require(!present(g.gcsServiceAccount()), "Unexpected service account");
            grant = "GKE_WORKLOAD_IDENTITY";
            location = "gs://[a-z0-9._-]+/";
        } else {
            throw ApiException.badRequest("Invalid workload identity");
        }
        require(allowedRoles(rules).contains(grant), "Identity not authorized");
        var roots = rules.getRoleLocations().getOrDefault(grant, List.of());
        for (String uri : c.allowedLocations()) {
            require(uri.matches(location + "[A-Za-z0-9_./=-]+") && !uri.contains("..")
                    && !(uri + "/").contains("/./") && !uri.substring(uri.indexOf("://") + 3).contains("//")
                    && roots.stream().anyMatch(root -> root.matches(location + "[A-Za-z0-9_./=-]+/")
                            && (uri + "/").startsWith(root)), "Unauthorized storage location");
        }
    }

    private static void cloud(String endpoint, String pattern, Authentication rules) {
        require(present(endpoint), "Missing endpoint");
        if (!endpoint.matches(pattern)) custom(endpoint, rules);
    }

    private static void custom(String endpoint, Authentication rules) {
        if (!present(endpoint)) return;
        String url = endpoint.contains("://") ? endpoint : "https://" + endpoint;
        StorageConfigs.requireEndpoint(url);
        var realm = RequestContext.boundRealm().orElse(null);
        if (!rules.getRealmEndpoints().isEmpty() || (realm != null && realm.managed())) {
            require(realm != null && rules.getRealmEndpoints().getOrDefault(
                    realm.instanceId() + "-" + realm.realmId(), List.of()).contains(url),
                    "Endpoint not authorized for this realm");
        }
        require(rules.isAllowCustomEndpoint() && rules.getAllowedEndpoints().contains(url)
                && (rules.isAllowHttpEndpoint() || url.startsWith("https://")), "Endpoint not authorized");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw ApiException.badRequest(message);
    }
}
