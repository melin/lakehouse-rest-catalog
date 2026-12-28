// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.melin.lakehouse.rest.service.CatalogCredentialSource;
import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.dto.StorageDtos.AwsStorageConfigInfo;
import io.github.melin.lakehouse.rest.iceberg.dto.IcebergDtos;
import io.github.melin.lakehouse.rest.iceberg.service.IcebergCredentialService;
import io.github.melin.lakehouse.rest.lance.service.LanceStorageOptions;
import io.github.melin.lakehouse.rest.service.AssumeRoleClient;
import io.github.melin.lakehouse.rest.service.AssumeRoleCommand;
import io.github.melin.lakehouse.rest.service.CredentialContext;
import io.github.melin.lakehouse.rest.service.CredentialScope;
import io.github.melin.lakehouse.rest.service.DefaultStorageCredentialManager;
import io.github.melin.lakehouse.rest.service.S3SessionPolicy;
import io.github.melin.lakehouse.rest.service.S3TokenCredentialProvider;
import io.github.melin.lakehouse.rest.service.StsSession;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.CredentialCipher;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.VendedStorageCredential;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * 凭据『真签发』这条链的单元测试：作用域、session policy、四件套 vs 两件套、
 * 默认不启用的等价性、以及续期广告的判据。
 *
 * <p><b>为什么这些断言值得写。</b>本文档反复记的那几条缺口（G2 整桶、G4 缺三个键、
 * G12 键名对不上、G18 静默降级）都有一模一样的特征：不报错、不断言就发现不了，
 * 第一次暴露是在引擎侧 403，而错误信息与原因隔着几层。这里逐条把「输出长什么样」
 * 钉死在测试里，比在文档里写三遍有用。
 *
 * <p>不碰真实 STS：{@link AssumeRoleClient} 注入假实现，断言「传下去的那份命令」。
 * 真实的网络路径靠 e2e 覆盖，单测里假装调用成功只会得到一个「没抛异常」的结论。
 */
class VendingCredentialProviderTests {

    private static final String SECRET_KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";

    private final RestServerProperties properties = new RestServerProperties();

    private final CredentialCipher cipher = cipher(properties);

    private static CredentialCipher cipher(RestServerProperties properties) {
        properties.getStorage().setCredentialSecretKey(SECRET_KEY);
        return new CredentialCipher(properties);
    }

    // ------------------------------------------------------------------ 作用域

    @Test
    void scopeDerivesPrefixFromTableLocation() {
        CredentialScope scope = CredentialScope.resolve("s3://warehouse/wh/db.db/orders", false);

        assertNotNull(scope);
        assertEquals("warehouse", scope.bucket());
        assertEquals(List.of("wh/db.db/orders"), scope.readPrefixes());
        assertEquals(List.of("arn:aws:s3:::warehouse/wh/db.db/orders/*"), scope.objectArns(scope.readPrefixes()));
        // 尾部斜杠不该产生 "orders//*" 这种永远不匹配的策略
        assertEquals(List.of("arn:aws:s3:::warehouse/wh/db.db/orders/*"),
                scope.objectArns(CredentialScope.resolve("s3://warehouse/wh/db.db/orders/", false)
                        .readPrefixes()));
        assertTrue(scope.writePrefixes().isEmpty(), "只读请求不该带写路径");
    }

    @Test
    void scopeAtBucketRootCannotBeNarrowed() {
        CredentialScope scope = CredentialScope.resolve("s3://warehouse", false);

        assertNotNull(scope);
        assertTrue(scope.bucketRoot());
        // 桶根的前缀条件是 "*"：空串在 StringLike 里只匹配「空前缀」，不是「整桶」
        assertEquals(List.of("*"), scope.listPrefixes());
    }

    @Test
    void scopeIsNullWhenLocationIsNotARecognisedUri() {
        assertNull(CredentialScope.resolve(null, false));
        assertNull(CredentialScope.resolve("/local/path", false));
        // file:// 的 authority 是空的，认不出桶名 —— 不猜，返回 null 交给调用方决定
        assertNull(CredentialScope.resolve("file:///tmp/wh", false));
        // s3a:// 也能认出来：Iceberg 的客户端两种 scheme 都可能在用
        assertNotNull(CredentialScope.resolve("s3a://warehouse/wh/t", false));
    }

    // ------------------------------------------------------------------ session policy

    @Test
    void policyKeepsListBucketResourceAtBucketLevel() {
        String policy = S3SessionPolicy.build(CredentialScope.resolve("s3://wh/db/t", false));

        assertTrue(policy.contains("s3:GetObject"), policy);
        assertTrue(policy.contains("ReadTableObjects"), policy);
        assertTrue(policy.contains("ListTablePrefix"), policy);
        // 最容易写错的一条：ListBucket 的 Resource 必须是桶，前缀只能走 Condition
        assertTrue(policy.contains("\"Resource\":[\"arn:aws:s3:::wh\"]"), policy);
        assertTrue(policy.contains("s3:prefix"), policy);
        assertTrue(policy.contains("db/t/*"), policy);
        assertFalse(policy.contains("WriteTableObjects"), "只读请求不该有写语句: " + policy);
    }

    @Test
    void policyAddsWriteStatementOnlyWhenWriteIsRequested() {
        String policy = S3SessionPolicy.build(CredentialScope.resolve("s3://wh/db/t", true));

        assertTrue(policy.contains("WriteTableObjects"), policy);
        assertTrue(policy.contains("s3:PutObject"), policy);
        // 中断的分片上传不清理会持续计费，而清理它需要这个动作
        assertTrue(policy.contains("s3:AbortMultipartUpload"), policy);
        assertTrue(policy.contains("s3:DeleteObject"), policy);
    }

    // ------------------------------------------------------------------ STS 签发

    @Test
    void stsProviderVendsFourKeysAndAdvertisesItsOwnName() {
        FakeSts sts = new FakeSts();
        DefaultStorageCredentialManager manager = managerWith(new S3TokenCredentialProvider(properties, cipher, sts));
        properties.getCredential().setTtlSeconds(3600);
        RequestContext.setPrincipal("alice");
        try {
            VendedStorageCredential vended =
                    manager.vend(awsWithRole("arn:aws:iam::123:role/lakehouse"), "t1",
                            "s3://wh/db/t");
            Map<String, String> token = vended.token();

            assertEquals("AKIA-SESSION", token.get("s3.access-key-id"));
            assertEquals("SECRET-SESSION", token.get("s3.secret-access-key"));
            assertEquals("TOKEN-SESSION", token.get("s3.session-token"));
            assertNotNull(token.get("s3.session-token-expires-at-ms"));
            // Paimon 的引擎键名也要给，否则 paimon-s3 翻译出来的键 Hadoop 不认
            assertEquals("AKIA-SESSION", token.get("s3.access-key"));
            assertEquals("SECRET-SESSION", token.get("s3.secret-key"));
            // 服务端自己的材料一律不下发
            assertFalse(token.containsKey("s3.role-arn"));
            assertFalse(token.containsKey("s3.sts-endpoint"));

            assertEquals(VendedStorageCredential.SOURCE_STS_SESSION, vended.source());
            assertEquals("s3-token", vended.provider());
            assertTrue(vended.shortLived(), "短期凭据必须带非零的 expireTimeInMs");
            assertTrue(vended.hasSecrets());

            AssumeRoleCommand command = sts.last.get();
            assertNotNull(command, "provider 启用时应当真的去换票");
            assertEquals("arn:aws:iam::123:role/lakehouse", command.roleArn());
            assertEquals(3600, command.duration().toSeconds());
            assertEquals("lh-alice-t1", command.roleSessionName());
            assertTrue(command.policy().contains("db/t/*"), command.policy());
        } finally {
            RequestContext.clear();
        }
    }

    /**
     * 配了 {@code roleArn} 又填了 AK/SK：**签发照走，那对钥匙是签名身份**。
     *
     * <p>这条断言的方向曾经是反的——「有静态凭据就让 STS 让路」。那条规则的成立前提是
     * 「catalog 上的钥匙是调用方明确的数据面决定，STS 只是服务端的默认策略，策略不覆盖决定」。
     * 而钥匙的用途在「同时配了 {@code roleArn}」时已经变了：它不再是发给引擎的凭据，
     * 而是服务端拿去 assume 这个角色时的调用方身份。此时若仍让转发档抢先，
     * 一个「填了角色也填了最低权限钥匙」的 catalog 就永远走转发——配置里写着换票，
     * 运行时从未发生，而界面上一切正常。
     *
     * <p>配置面的「静态凭据与 {@code roleArn} 互斥（400）」已经删掉，所以这条顺序
     * 是新语义的唯一落点：改回去不会有任何报错，只有这里会红。
     */
    @Test
    void roleArnWinsOverTheKeysItUsesToSign() {
        FakeSts sts = new FakeSts();
        DefaultStorageCredentialManager manager = managerWith(new S3TokenCredentialProvider(properties, cipher, sts));

        VendedStorageCredential vended = manager.vend(
                awsWithRoleAndKeys("arn:aws:iam::123:role/lakehouse", "AKIA-STATIC", "SECRET-STATIC"),
                "t1", "s3://wh/db/t");

        AssumeRoleCommand command = sts.last.get();
        assertNotNull(command, "填了角色就该去换票，不能因为同时填了钥匙而退回转发");
        assertTrue(command.hasCallerCredentials(), "catalog 的那对钥匙是 assume 的调用方身份");
        assertEquals("AKIA-STATIC", command.callerAccessKey());
        assertEquals("SECRET-STATIC", command.callerSecretKey());
        // 下发的是票，绝不是那把长期钥匙
        assertEquals(VendedStorageCredential.SOURCE_STS_SESSION, vended.source());
        assertEquals("AKIA-SESSION", vended.token().get("s3.access-key-id"));
        assertTrue(vended.shortLived());
    }

    /**
     * 没配 {@code roleArn} 时，那把钥匙退回纯数据面凭据：原样转发，绝不编 session token。
     *
     * <p>假 token 会被 S3 以 {@code InvalidToken} 拒绝每一次请求，而错误文本只说令牌无效，
     * 不提「这个来源本来就没有令牌」。
     */
    @Test
    void withoutARoleTheCatalogKeysAreForwardedAsTheyAre() {
        FakeSts sts = new FakeSts();
        DefaultStorageCredentialManager manager = managerWith(new S3TokenCredentialProvider(properties, cipher, sts));

        VendedStorageCredential vended = manager.vend(
                awsWithRoleAndKeys(null, "AKIA-STATIC", "SECRET-STATIC"), "t1", "s3://wh/db/t");

        assertNull(sts.last.get(), "没有角色可 assume，不该有任何远程调用");
        assertEquals(VendedStorageCredential.SOURCE_STATIC_CREDENTIALS, vended.source());
        assertEquals("AKIA-STATIC", vended.token().get("s3.access-key-id"));
        assertEquals("SECRET-STATIC", vended.token().get("s3.secret-access-key"));
        assertFalse(vended.token().containsKey("s3.session-token"));
        assertEquals(0L, vended.expireTimeInMs(), "静态凭据的 expireTimeInMs 恒为 0");
        assertFalse(vended.shortLived());
    }

    @Test
    void stsProviderIsSkippedWhenStsUnavailable() {
        FakeSts sts = new FakeSts();
        DefaultStorageCredentialManager manager = managerWith(new S3TokenCredentialProvider(properties, cipher, sts));

        AwsStorageConfigInfo config = new AwsStorageConfigInfo(List.of("s3://wh/db/t"),
                null, "arn:aws:iam::123:role/lakehouse", null, null, null, null, "us-east-1",
                null, null, Boolean.TRUE, null, null, null, null, null, null);

        VendedStorageCredential vended = manager.vend(config, "t1", "s3://wh/db/t");

        assertNull(sts.last.get());
        assertEquals(VendedStorageCredential.SOURCE_STS_UNAVAILABLE, vended.source());
        assertFalse(vended.token().containsKey("s3.access-key-id"));
        assertEquals("us-east-1", vended.token().get("s3.region"), "定位配置仍要下发");
    }

    /**
     * {@code noInlinePolicy=true}：命令里不带 policy，其余一概不变。
     *
     * <p>这条断言的就是「省略 policy」这个动作本身。**不能只看「没抛异常」**：
     * 一个把 policy 传成空串的实现同样不抛，而 VAST 收到空 {@code Policy} 很可能还是 501，
     * 或者更糟——收到一个语法非法的字符串。所以断言 {@code null}，不是「空」。
     */
    @Test
    void noInlinePolicyOmitsTheSessionPolicyWithoutChangingTheTicket() {
        FakeSts sts = new FakeSts();
        DefaultStorageCredentialManager manager = managerWith(new S3TokenCredentialProvider(properties, cipher, sts));
        RequestContext.setPrincipal("alice");
        try {
            VendedStorageCredential vended = manager.vend(awsWithoutInlinePolicy(), "t1", "s3://wh/db/t");

            AssumeRoleCommand command = sts.last.get();
            assertNotNull(command, "noInlinePolicy 只影响 policy，不该让签发本身被跳过");
            assertNull(command.policy(), "VAST 这类 S3 兼容实现收到 Policy 会回 501");
            // 四件套照发：少了 session token，Iceberg 在第一次续期时才 checkState 失败
            assertEquals("TOKEN-SESSION", vended.token().get("s3.session-token"));
            assertEquals(VendedStorageCredential.SOURCE_STS_SESSION, vended.source());
            assertTrue(vended.shortLived(), "不发 policy 不等于不发短命票");
        } finally {
            RequestContext.clear();
        }
    }

    /**
     * 不带 policy 之后，那个「认不出作用域就不签」的拒绝**更重要**。
     *
     * <p>带 policy 时签错了最多是收窄得不准；不带 policy 时把一份角色权限整份发出去，
     * 而日志里仍然只有一行正常签发。所以这条路径必须继续拒绝，不能因为「反正不带 policy」
     * 就顺手放过。
     */
    @Test
    void noInlinePolicyStillRefusesLocationsItCannotScope() {
        FakeSts sts = new FakeSts();
        DefaultStorageCredentialManager manager = managerWith(new S3TokenCredentialProvider(properties, cipher, sts));

        VendedStorageCredential vended = manager.vend(awsWithoutInlinePolicy(), "t1", "/local/warehouse");

        assertNull(sts.last.get(), "认不出作用域时不该去换票");
        assertEquals(VendedStorageCredential.PROVIDER_RELAY, vended.provider());
        assertEquals(VendedStorageCredential.SOURCE_ENVIRONMENT, vended.source());
    }

    // ------------------------------------------------------------------ 审计归因（session tags）

    /**
     * 默认**不带** tags。
     *
     * <p>这条不是「顺手断一下默认值」，而是一个会让升级即故障的外部前提：
     * 被 assume 的角色信任策略没放行 {@code sts:TagSession} 时，带 tag 的调用回
     * {@code AccessDenied}，现象是「配置没改、读表全 503」。所以默认必须是「不传」。
     */
    @Test
    void sessionTagsAreLeftOutOfTheRequestUnlessTheDeploymentOptsIn() {
        FakeSts sts = new FakeSts();
        DefaultStorageCredentialManager manager = managerWith(new S3TokenCredentialProvider(properties, cipher, sts));
        RequestContext.setPrincipal("alice");
        try {
            manager.vend(awsWithRole("arn:aws:iam::123:role/lakehouse"), "t1", "s3://wh/db/t");

            assertTrue(sts.last.get().tags().isEmpty(), "默认必须不带 tags");
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void sessionTagsNameThePrincipalTheScopeAndTheDirection() {
        properties.getCredential().setSessionTags(true);
        FakeSts sts = new FakeSts();
        DefaultStorageCredentialManager manager = managerWith(new S3TokenCredentialProvider(properties, cipher, sts));
        RequestContext.setPrincipal("user:alice@corp/x");
        try {
            manager.vend(awsWithRole("arn:aws:iam::123:role/lakehouse"), "db.orders", "s3://wh/db/orders");

            Map<String, String> tags = sts.last.get().tags();
            assertEquals("user:alice@corp/x", tags.get("lh:principal"), "三个 tag 里只有主体是外部输入");
            assertEquals("db.orders", tags.get("lh:scope"));
            assertEquals("read", tags.get("lh:access"), "引擎侧目前一律按只读签");
        } finally {
            RequestContext.clear();
        }
    }

    /**
     * tag 值里出现 STS 不认识的字符时不能原样发。
     *
     * <p>目录服务的主体标识常带逗号（{@code cn=alice,ou=people}），而逗号**不在**
     * tag 的字符集里。原样发出去的表现是签名阶段 {@code ValidationError}——
     * 与「策略不允许」长得完全不一样，排障时会往 IAM 上找。
     */
    @Test
    void sessionTagValuesAreSanitisedToTheStsCharset() {
        CredentialContext context = new CredentialContext(awsWithRole("arn:aws:iam::1:role/r"),
                "t1", "s3://wh/db/t", "cn=alice,ou=people", true);

        Map<String, String> tags = context.sessionTags();

        assertEquals("cn=alice-ou=people", tags.get("lh:principal"));
        assertFalse(tags.get("lh:principal").contains(","), tags.get("lh:principal"));
        assertEquals("write", tags.get("lh:access"), "服务端自己写元数据时是写票");
        // 主体为空时给占位值：空串会被 STS 拒，而报错只提 value 不提哪个 tag
        assertEquals("service", new CredentialContext(awsWithRole("arn:aws:iam::1:role/r"),
                "t1", "s3://wh/db/t", null, false).sessionTags().get("lh:principal"));
    }

    @Test
    void disabledProviderChainKeepsTheRelayBehaviour() {
        FakeSts sts = new FakeSts();
        // 显式清空：缺省是开（三家签发器）。本用例要的是「provider bean 在容器里但没启用」
        properties.getCredential().setProviders(List.of());
        DefaultStorageCredentialManager manager = new DefaultStorageCredentialManager(
                properties, cipher, List.of(new S3TokenCredentialProvider(properties, cipher, sts)));

        VendedStorageCredential vended = manager.vend(
                awsWithRoleAndKeys("arn:aws:iam::123:role/lakehouse", "AKIA-CATALOG", "SECRET-CATALOG"),
                "t1", "s3://wh/db/t");

        assertNull(sts.last.get(), "默认配置下不该有任何远程调用");
        assertEquals(VendedStorageCredential.PROVIDER_RELAY, vended.provider());
        // 填了 roleArn 又填了钥匙，但链是空的：这时钥匙是数据面凭据，转发出去
        assertEquals(VendedStorageCredential.SOURCE_STATIC_CREDENTIALS, vended.source());
        assertEquals("AKIA-CATALOG", vended.token().get("s3.access-key-id"));
        assertEquals(0L, vended.expireTimeInMs());
    }

    @Test
    void unknownProviderNameFailsAtStartup() {
        properties.getCredential().setProviders(List.of("s3-tokn"));

        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> new DefaultStorageCredentialManager(properties, cipher, List.of()));

        assertTrue(failure.getMessage().contains("s3-tokn"), failure.getMessage());
        assertTrue(failure.getMessage().contains("unknown provider"), failure.getMessage());
    }

    @Test
    void providerWithoutRoleArnDeclinesInsteadOfSigning() {
        FakeSts sts = new FakeSts();
        DefaultStorageCredentialManager manager = managerWith(new S3TokenCredentialProvider(properties, cipher, sts));

        VendedStorageCredential vended =
                manager.vend(awsWithRole(null), "t1", "s3://wh/db/t");

        assertNull(sts.last.get());
        assertEquals(VendedStorageCredential.PROVIDER_RELAY, vended.provider());
        assertEquals(VendedStorageCredential.SOURCE_ENVIRONMENT, vended.source());
    }

    // ------------------------------------------------------------------ 缓存比例

    @Test
    void cacheKeepsShortLivedCredentialsForOnlyAFractionOfTheirLifetime() {
        io.github.melin.lakehouse.rest.service.StorageCredentialCache cache =
                new io.github.melin.lakehouse.rest.service.StorageCredentialCache(properties);
        long now = System.currentTimeMillis();
        long oneHour = 3600L;

        // 8 分钟前签的：缓存期 9 分钟，还剩 1 分钟 → 命中
        VendedStorageCredential fresh = new VendedStorageCredential(Map.of("k", "v"), oneHour,
                io.github.melin.lakehouse.rest.dto.ManagementEnums.StorageType.S3,
                VendedStorageCredential.SOURCE_STS_SESSION,
                VendedStorageCredential.PROVIDER_S3_TOKEN, now - 8 * 60_000L + oneHour * 1000L);
        cache.put("a", fresh, now - 8 * 60_000L);
        assertTrue(cache.get("a").isPresent(), "8 分钟时仍在缓存期内");

        // 10 分钟前签的：缓存期已过 → 未命中（但凭据本身还没过期）
        VendedStorageCredential older = new VendedStorageCredential(Map.of("k", "v"), oneHour,
                io.github.melin.lakehouse.rest.dto.ManagementEnums.StorageType.S3,
                VendedStorageCredential.SOURCE_STS_SESSION,
                VendedStorageCredential.PROVIDER_S3_TOKEN, now - 10 * 60_000L + oneHour * 1000L);
        cache.put("b", older, now - 10 * 60_000L);
        assertTrue(cache.get("b").isEmpty(), "10 分钟时应已按比例失效");
    }

    @Test
    void cacheKeepsStaticCredentialsForTheFullTtl() {
        io.github.melin.lakehouse.rest.service.StorageCredentialCache cache =
                new io.github.melin.lakehouse.rest.service.StorageCredentialCache(properties);
        long now = System.currentTimeMillis();

        VendedStorageCredential staticCredential = new VendedStorageCredential(Map.of("k", "v"), 3600L,
                io.github.melin.lakehouse.rest.dto.ManagementEnums.StorageType.S3,
                VendedStorageCredential.SOURCE_STATIC_CREDENTIALS);
        cache.put("s", staticCredential, now - 10 * 60_000L);

        assertTrue(cache.get("s").isPresent(), "静态凭据没有「快过期」，不该按比例缩短");
        assertEquals(now - 10 * 60_000L + 3600_000L, cache.get("s").orElseThrow().expiresAtMillis());
    }

    // ------------------------------------------------------------------ 续期广告

    @Test
    void refreshEndpointIsAdvertisedOnlyForShortLivedCredentials() {
        // 三个依赖都不参与 refreshConfig 的路径拼装，传 null 即可
        IcebergCredentialService service = new IcebergCredentialService(null, null, null, null);
        List<IcebergDtos.StorageCredential> entries =
                List.of(new IcebergDtos.StorageCredential("s3://wh/db/t", Map.of("s3.session-token", "fixture")));

        IcebergCredentialService.Delegated shortLived =
                new IcebergCredentialService.Delegated(entries, true);
        Map<String, String> config = service.refreshConfig("lh", List.of("db"), "orders", shortLived);
        assertNotNull(config);
        assertEquals("v1/lh/namespaces/db/tables/orders/credentials", config.get("credentials.uri"));
        assertEquals("/v1/lh/namespaces/db/tables/orders/credentials",
                config.get("client.refresh-credentials-endpoint"));

        var other = new IcebergCredentialService.Delegated(
                List.of(new IcebergDtos.StorageCredential("gs://wh/db/t", Map.of())), true);
        assertFalse(service.refreshConfig("lh", List.of("db"), "orders", other).containsKey("credentials.uri"));

        IcebergCredentialService.Delegated relay = new IcebergCredentialService.Delegated(entries, false);
        assertNull(service.refreshConfig("lh", List.of("db"), "orders", relay),
                "转发档没有可续的东西，不该广告续期端点");
        assertNull(service.refreshConfig("lh", List.of("db"), "orders", null));
    }

    @Test
    void multiLevelNamespaceIsEncodedWithTheSpecSeparator() {
        // 三个依赖都不参与 refreshConfig 的路径拼装，传 null 即可
        IcebergCredentialService service = new IcebergCredentialService(null, null, null, null);
        IcebergCredentialService.Delegated delegated = new IcebergCredentialService.Delegated(
                List.of(new IcebergDtos.StorageCredential("s3://wh/db/t", Map.of())), true);

        Map<String, String> config =
                service.refreshConfig("lh", List.of("a", "b"), "t", delegated);

        // 层级之间是 %1F，与控制器里 NamespacePaths.parse 的分隔符同源
        assertEquals("/v1/lh/namespaces/a%1Fb/tables/t/credentials",
                config.get("client.refresh-credentials-endpoint"));
    }

    @Test
    void loadCredentialsResponseCarriesBothFieldNames() {
        List<IcebergDtos.StorageCredential> entries =
                List.of(new IcebergDtos.StorageCredential("s3://wh/db/t", Map.of("s3.access-key-id", "AK")));

        String json = Json.write(new IcebergDtos.LoadCredentialsResponse(entries));

        assertTrue(json.contains("\"storage-credentials\""), json);
        assertTrue(json.contains("\"credentials\""), json);
    }

    // ------------------------------------------------------------------ Lance 键名

    @Test
    void lanceStorageOptionsUseAwsKeyNames() {
        Map<String, String> options = LanceStorageOptions.fromS3(Map.of(
                "s3.access-key-id", "AK",
                "s3.secret-access-key", "SK",
                "s3.session-token", "TOKEN",
                "s3.region", "us-east-1",
                "s3.endpoint", "http://minio.internal:9000",
                "s3.path-style-access", "true"));

        assertEquals("AK", options.get("aws_access_key_id"));
        assertEquals("SK", options.get("aws_secret_access_key"));
        assertEquals("TOKEN", options.get("aws_session_token"));
        assertEquals("us-east-1", options.get("aws_region"));
        assertEquals("http://minio.internal:9000", options.get("aws_endpoint"));
        assertEquals("true", options.get("allow_http"), "明文端点要显式放行");
        assertFalse(options.containsKey("s3.access-key-id"), "不该残留 s3.* 键: " + options);
    }

    @Test
    void lanceStorageOptionsPassThroughNonObjectStoreKeys() {
        // FILE 存储的 token 是自包含字段，与对象存储无关，不能被翻译吃掉
        Map<String, String> options = LanceStorageOptions.fromS3(Map.of(
                "accessKeyId", "PAIMON-t1",
                "expiration", "2026-10-29T00:00:00Z"));

        assertEquals("PAIMON-t1", options.get("accessKeyId"));
        assertEquals("2026-10-29T00:00:00Z", options.get("expiration"));
    }

    // ------------------------------------------------------------------ 工具

    @Test
    void reportedSourceTracksSigningFallbackAndLegacySigner() {
        var config = awsWithRoleAndKeys("arn:aws:iam::123:role/lakehouse", "synthetic", "synthetic-secret");
        var provider = new S3TokenCredentialProvider(properties, cipher, new FakeSts());
        properties.getCredential().setProviders(List.of("  " + provider.name() + "  "));
        var manager = new DefaultStorageCredentialManager(properties, cipher, List.of(provider));
        var legacy = awsWithRole(config.roleArn());
        for (var catalog : List.of(config, legacy)) {
            assertEquals("VENDED", CatalogCredentialSource.ofStored(catalog, properties).mode().name());
            assertEquals(VendedStorageCredential.SOURCE_STS_SESSION,
                    manager.vend(catalog, "t1", "s3://wh/db/t").source());
        }
        properties.getCredential().setRequireCatalogSigner(true);
        assertEquals("INVALID", CatalogCredentialSource.ofStored(legacy, properties).mode().name());
        properties.getCredential().setProviders(List.of());
        var relay = new DefaultStorageCredentialManager(properties, cipher, List.of());
        assertEquals("STATIC", CatalogCredentialSource.ofStored(config, properties).mode().name());
        assertEquals(VendedStorageCredential.SOURCE_STATIC_CREDENTIALS, relay.vend(config, "t1", "s3://wh/db/t").source());
        assertEquals("LEGACY_ENV", CatalogCredentialSource.ofStored(legacy, properties).mode().name());
        assertEquals(VendedStorageCredential.SOURCE_ENVIRONMENT, relay.vend(legacy, "t1", "s3://wh/db/t").source());
        properties.getCredentialManager().setType("noop");
        assertEquals("DISABLED", CatalogCredentialSource.ofStored(config, properties).mode().name());
        assertEquals("DISABLED", CatalogCredentialSource.of(config, properties).mode().name());
    }

    @Test
    void malformedStsSessionCannotBecomeStaticCredentials() {
        for (StsSession invalid : List.of(new StsSession("key", "secret", "token", null),
                new StsSession("key", "secret", "token", Instant.EPOCH),
                new StsSession("key", "secret", "", Instant.now().plusSeconds(600)))) {
            var manager = managerWith(new S3TokenCredentialProvider(properties, cipher, command -> invalid));
            ApiException error = assertThrows(ApiException.class,
                    () -> manager.vend(awsWithRole("arn:aws:iam::123:role/lakehouse"), "t1", "s3://wh/db/t"));
            assertEquals(503, error.getStatus());
        }
    }

    private DefaultStorageCredentialManager managerWith(S3TokenCredentialProvider provider) {
        properties.getCredential().setProviders(List.of(provider.name()));
        return new DefaultStorageCredentialManager(properties, cipher, List.of(provider));
    }

    private static AwsStorageConfigInfo awsWithRole(String roleArn) {
        return new AwsStorageConfigInfo(List.of("s3://wh/db/t"), null, roleArn, null, null, null, null,
                "us-east-1", null, null, null, null, null, null, null, null, null);
    }

    /** 同样的 catalog，外加一对「用来 assume」的钥匙（库内形态由调用方密封）。 */
    private AwsStorageConfigInfo awsWithRoleAndKeys(String roleArn, String accessKey, String plainSecret) {
        return new AwsStorageConfigInfo(List.of("s3://wh/db/t"), null, roleArn, null, null, null, null,
                "us-east-1", null, null, null, null, null, null, null,
                accessKey, cipher.seal(plainSecret));
    }

    /** 同样的 catalog，外加 {@code noInlinePolicy=true}（VAST 那类不接受 policy 的存储）。 */
    private static AwsStorageConfigInfo awsWithoutInlinePolicy() {
        return new AwsStorageConfigInfo(List.of("s3://wh/db/t"), null,
                "arn:aws:iam::123:role/lakehouse", null, null, null, null,
                "us-east-1", null, null, null, Boolean.TRUE, null, null, null, null, null);
    }

    /** 假 STS：只记录最后一次命令，返回一个固定寿命的会话。 */
    private static final class FakeSts implements AssumeRoleClient {

        private final AtomicReference<AssumeRoleCommand> last = new AtomicReference<>();

        @Override
        public StsSession assumeRole(AssumeRoleCommand command) {
            last.set(command);
            return new StsSession("AKIA-SESSION", "SECRET-SESSION", "TOKEN-SESSION",
                    Instant.now().plus(Duration.ofSeconds(command.duration().toSeconds())));
        }
    }

    /**
     * P2-2 身份分层：本部署不允许拿服务端自己的身份去 assume 时，缺钥匙就**失败**。
     *
     * <p>「失败」而不是「退回默认链」是这个开关的全部意义：默认链的表现是
     * 「能跑，但 CloudTrail 里只有服务端那个万能身份」，而这正是要消除的东西。
     * 因此这里同时断言**一次 STS 都没打**——拒绝要发生在请求之前，而不是请求之后。
     */
    @Test
    void requireCatalogSignerRefusesToFallBackToTheServerIdentity() {
        FakeSts sts = new FakeSts();
        DefaultStorageCredentialManager manager =
                managerWith(new S3TokenCredentialProvider(properties, cipher, sts));
        properties.getCredential().setRequireCatalogSigner(true);

        ApiException rejected = assertThrows(ApiException.class,
                () -> manager.vend(awsWithRole("arn:aws:iam::123:role/lakehouse"), "t1", "s3://wh/db/t"));

        assertEquals(503, rejected.getStatus());
        assertTrue(rejected.getMessage().contains("require-catalog-signer"), rejected.getMessage());
        assertNull(sts.last.get(), "拒绝要发生在调用云之前");
    }

    /** 同一开关下，catalog 自带钥匙时照常签发——开关约束的是「身份从哪来」，不是「别签」。 */
    @Test
    void requireCatalogSignerStillSignsWhenTheCatalogCarriesItsOwnKeys() {
        FakeSts sts = new FakeSts();
        DefaultStorageCredentialManager manager =
                managerWith(new S3TokenCredentialProvider(properties, cipher, sts));
        properties.getCredential().setRequireCatalogSigner(true);

        VendedStorageCredential vended = manager.vend(
                awsWithRoleAndKeys("arn:aws:iam::123:role/lakehouse", "AKIA-CATALOG", "SECRET-CATALOG"),
                "t1", "s3://wh/db/t");

        assertEquals(VendedStorageCredential.SOURCE_STS_SESSION, vended.source());
        assertEquals("AKIA-CATALOG", sts.last.get().callerAccessKey());
    }

    /** {@link CredentialContext} 的会话名规整：STS 的字符集不含 {@code /} 与 {@code :}。 */
    @Test
    void roleSessionNameIsSanitisedToTheStsCharacterSet() {
        CredentialContext context = new CredentialContext(awsWithRole("arn:aws:iam::1:role/r"),
                "t1", "s3://wh/db/t", "user:alice@corp/x", false);

        String name = context.roleSessionName();

        assertTrue(name.matches("[\\w+=,.@-]{2,64}"), name);
        assertFalse(name.contains(":"), name);
        assertFalse(name.contains("/"), name);
    }
}
