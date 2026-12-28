// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.dto.StorageDtos.AwsStorageConfigInfo;
import io.github.melin.lakehouse.rest.service.AssumeRoleClient;
import io.github.melin.lakehouse.rest.service.AssumeRoleCommand;
import io.github.melin.lakehouse.rest.service.DefaultStorageCredentialManager;
import io.github.melin.lakehouse.rest.service.S3TokenCredentialProvider;
import io.github.melin.lakehouse.rest.service.StorageCredentialCache;
import io.github.melin.lakehouse.rest.service.StorageFileIoFactory;
import io.github.melin.lakehouse.rest.service.StorageRuntimePolicy;
import io.github.melin.lakehouse.rest.service.StsSession;
import io.github.melin.lakehouse.rest.support.CredentialCipher;
import io.github.melin.lakehouse.rest.support.VendedStorageCredential;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * 服务端自己那张票（catalog 级作用域）的行为。
 *
 * <p><b>为什么单独一个测试类。</b>「服务端也是凭据消费者」这件事（设计稿 §5.7）
 * 容易在实现时被当成「顺手复用一下引擎的票」。两者的差别不是性能，而是正确性：
 * 引擎的票按一张表签，服务端要列目录、删表目录、跨表核对文件——拿表级票去干这些，
 * 表现是 403，而报错指向存储、与 catalog 无关。所以这里的断言都是**作用域的形状**，
 * 而不是「方法没抛异常」。
 *
 * <p>不碰真实 STS：{@link AssumeRoleClient} 注入假实现，断言「传下去的那份命令」。
 */
class ServerSideCredentialTests {

    private static final String SECRET_KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";

    private final RestServerProperties properties = new RestServerProperties();

    private final CredentialCipher cipher = cipher(properties);

    private static CredentialCipher cipher(RestServerProperties properties) {
        properties.getStorage().setCredentialSecretKey(SECRET_KEY);
        return new CredentialCipher(properties);
    }

    // ------------------------------------------------------------------ 作用域

    @Test
    void catalogScopeCoversEveryAllowedLocation() {
        FakeSts sts = new FakeSts();
        List<String> locations = List.of("s3://wh/db1/t1", "s3://wh/db2/t2");

        VendedStorageCredential vended = managerWith(sts)
                .vendForCatalog(aws("arn:aws:iam::1:role/r", locations), "cat-1", locations, false);

        String policy = sts.last.get().policy();
        // 两个位置都要在票里：少一个的表现是「其中一张表读到一半 403」
        assertTrue(policy.contains("db1/t1/*"), policy);
        assertTrue(policy.contains("db2/t2/*"), policy);
        assertTrue(vended.shortLived(), "签的是短期票");
        assertTrue(vended.token().containsKey("s3.session-token"), vended.token().toString());
    }

    @Test
    void catalogScopeKeepsOneListBucketResourcePerBucket() {
        FakeSts sts = new FakeSts();
        List<String> locations = List.of("s3://wh-a/db/t", "s3://wh-b/db/t");

        managerWith(sts).vendForCatalog(aws("arn:aws:iam::1:role/r", locations), "cat-1",
                locations, false);

        String policy = sts.last.get().policy();
        // ListBucket 的 Resource 是桶：两个桶就是两个 ARN，前缀仍然只能走 Condition
        assertTrue(policy.contains("arn:aws:s3:::wh-a"), policy);
        assertTrue(policy.contains("arn:aws:s3:::wh-b"), policy);
        assertTrue(policy.contains("s3:prefix"), policy);
    }

    @Test
    void catalogWriteTicketCarriesWriteObjects() {
        List<String> locations = List.of("s3://wh/db1/t1");

        FakeSts readSts = new FakeSts();
        managerWith(readSts).vendForCatalog(aws("arn:aws:iam::1:role/r", locations), "cat-1",
                locations, false);
        assertFalse(readSts.last.get().policy().contains("WriteTableObjects"),
                "只读票不该带写权限: " + readSts.last.get().policy());

        FakeSts writeSts = new FakeSts();
        managerWith(writeSts).vendForCatalog(aws("arn:aws:iam::1:role/r", locations), "cat-1",
                locations, true);
        String policy = writeSts.last.get().policy();
        // 删表目录要 DeleteObject；写元数据要 PutObject。少这条的表现是「删到一半 403」
        assertTrue(policy.contains("WriteTableObjects"), policy);
        assertTrue(policy.contains("s3:DeleteObject"), policy);
    }

    @Test
    void catalogTicketIsNamedAfterTheCatalogNotATable() {
        FakeSts sts = new FakeSts();
        List<String> locations = List.of("s3://wh/db1/t1");
        RequestContext.setPrincipal("alice");
        try {
            managerWith(sts).vendForCatalog(aws("arn:aws:iam::1:role/r", locations), "cat-1",
                    locations, false);
        } finally {
            RequestContext.clear();
        }

        String sessionName = sts.last.get().roleSessionName();
        // 云侧审计里要能分开「某个用户读了某张表」与「服务端自己取票」
        assertTrue(sessionName.startsWith("lh-alice-catalog-"), sessionName);
        assertTrue(sessionName.matches("[\\w+=,.@-]{2,64}"), sessionName);
    }

    @Test
    void catalogScopeRefusesToSignWhenNoLocationIsRecognisable() {
        FakeSts sts = new FakeSts();
        List<String> locations = List.of("file:///tmp/wh");

        VendedStorageCredential vended = managerWith(sts)
                .vendForCatalog(aws("arn:aws:iam::1:role/r", locations), "cat-1", locations, false);

        // 认不出桶名时不签：整桶票看起来生效、实际把收窄整个跳过
        assertNull(sts.last.get(), "认不出作用域时不该调用 STS");
        assertFalse(vended.token().containsKey("s3.session-token"), vended.token().toString());
    }

    @Test
    void emptyAllowedLocationsYieldNoTicket() {
        FakeSts sts = new FakeSts();

        VendedStorageCredential vended = managerWith(sts)
                .vendForCatalog(aws("arn:aws:iam::1:role/r", List.of()), "cat-1", List.of(), false);

        assertNull(sts.last.get());
        // 只剩定位键：这是「没有位置可收窄，于是不发密钥」的形状
        assertEquals(Map.of("s3.region", "us-east-1"), vended.token());
    }

    @Test
    void disabledProviderChainKeepsCatalogVendingUnchanged() {
        FakeSts sts = new FakeSts();
        // 显式清空：缺省是**开**（三家签发器），本用例测的是「没启用签发」那一档，
        // 不能靠缺省值——靠了就会在缺省值变化时变成「测了另一件事但仍然是绿的」
        properties.getCredential().setProviders(List.of());
        DefaultStorageCredentialManager manager = new DefaultStorageCredentialManager(
                properties, cipher, List.of(new S3TokenCredentialProvider(properties, cipher, sts)));
        List<String> locations = List.of("s3://wh/db1/t1");

        VendedStorageCredential vended = manager.vendForCatalog(
                aws("arn:aws:iam::1:role/r", locations), "cat-1", locations, false);

        assertNull(sts.last.get(), "链为空时不该有远程调用");
        assertEquals(VendedStorageCredential.PROVIDER_RELAY, vended.provider());
        assertFalse(vended.shortLived());
    }

    /**
     * 代码里的缺省值：三家签发器都开。
     *
     * <p>与 {@code LakehouseRestServerApplicationTests#credentialProvidersAreOnAtStartup} 有意重复，
     * 但读的东西不同：这里 {@code new} 一个空对象，验的是**纯代码默认**；那条读 Spring
     * 绑定后的值，验的是「代码默认 + application.yml 合起来的结果」。两层都要——这个
     * 缺省值曾经是空的，而它造成的后果是静默的：填了 {@code roleArn} 却没签过一张票，
     * 引擎拿到的仍是库里的永久密钥。
     */
    @Test
    void codeDefaultEnablesTheThreeProviders() {
        assertEquals(List.of(
                        VendedStorageCredential.PROVIDER_S3_TOKEN,
                        VendedStorageCredential.PROVIDER_AZURE_SAS,
                        VendedStorageCredential.PROVIDER_OSS_STS),
                new RestServerProperties().getCredential().getProviders());
    }

    // ------------------------------------------------------------------ 谁在签名

    /**
     * catalog 上带 AK/SK 时，服务端用**它**去换票，而不是 SDK 的默认链。
     *
     * <p>这对钥匙的含义是「这个 catalog 用谁的身份去 assume」——两个 catalog 可能落在
     * 不同的账号里，而默认链只有一份身份。传错时的报错是 {@code AccessDenied}
     * （角色信任策略只认某个账号），与「角色不存在」长得一样。
     */
    @Test
    void signsWithTheCatalogsOwnKeysWhenItHasThem() {
        FakeSts sts = new FakeSts();
        AwsStorageConfigInfo storage = new AwsStorageConfigInfo(
                List.of("s3://wh/db/t"), null, "arn:aws:iam::1:role/r", null, null, null, null,
                "us-east-1", null, null, null, null, null, null, null,
                "CATALOG-AK", cipher.seal("CATALOG-SK"));

        VendedStorageCredential vended = managerWith(sts)
                .vendForCatalog(storage, "cat-1", List.of("s3://wh/db/t"), false);

        AssumeRoleCommand command = sts.last.get();
        assertTrue(command.hasCallerCredentials(), "应当用 catalog 的钥匙签名");
        assertEquals("CATALOG-AK", command.callerAccessKey());
        // 签发档下发的是票，不是那把长期钥匙
        assertEquals(VendedStorageCredential.SOURCE_STS_SESSION, vended.source());
        assertFalse(vended.token().containsValue("CATALOG-SK"),
                "签名钥匙不该进下发键: " + vended.token());
    }

    /** 没给钥匙时交给 SDK 默认链（实例角色 / IRSA）——{@code null} 是「不指定」，不是空串。 */
    @Test
    void leavesSigningToTheDefaultChainWhenTheCatalogHasNoKeys() {
        FakeSts sts = new FakeSts();
        managerWith(sts).vendForCatalog(
                aws("arn:aws:iam::1:role/r", List.of("s3://wh/db/t")), "cat-1",
                List.of("s3://wh/db/t"), false);

        assertFalse(sts.last.get().hasCallerCredentials());
        assertNull(sts.last.get().callerAccessKey());
    }

    // ------------------------------------------------------------------ 缓存

    @Test
    void catalogAndTableTicketsNeverShareACacheKey() {
        AwsStorageConfigInfo storage = aws("arn:aws:iam::1:role/r", List.of("s3://wh/db/t"));

        String catalogKey = StorageCredentialCache.catalogKey("cat-1", storage, false);
        String tableKey = StorageCredentialCache.key("cat-1", storage, "s3://wh/db/t");

        assertNotEquals(catalogKey, tableKey);
        // 读写也要分开：共用一条缓存会把只读票发给要写的那次调用
        assertNotEquals(catalogKey, StorageCredentialCache.catalogKey("cat-1", storage, true));
        assertEquals(catalogKey, StorageCredentialCache.catalogKey("cat-1", storage, false));
    }

    @Test
    void promotionUsesAnotherCachedPolicyForTheSamePrincipal() {
        FakeSts sts = new FakeSts();
        var factory = new StorageFileIoFactory(
                new StorageRuntimePolicy(properties, List.of(managerWith(sts)), activeCatalogs()), new StorageCredentialCache(properties));
        var signed = catalog("promotion", aws("arn:aws:iam::1:role/r", List.of("s3://wh/db/orders")));
        RequestContext.setPrincipal("alice");
        try {
            factory.catalogOptionsFor(signed, false);
            String read = sts.last.get().policy();
            assertTrue(read.contains("s3:GetObject"));
            assertFalse(read.contains("s3:PutObject") || read.contains("s3:DeleteObject"));
            factory.catalogOptionsFor(signed, false);
            assertEquals(1, sts.calls.get());
            factory.catalogOptionsFor(signed, true);
            String write = sts.last.get().policy();
            assertTrue(write.contains("s3:PutObject") && write.contains("s3:DeleteObject"));
            factory.catalogOptionsFor(signed, true);
            assertEquals(2, sts.calls.get());
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    void catalogTicketIsCachedButStaticRelayIsNot() {
        FakeSts sts = new FakeSts();
        List<String> locations = List.of("s3://wh/db1/t1", "s3://wh/db2/t2");
        DefaultStorageCredentialManager manager = managerWith(sts);
        StorageCredentialCache cache = new StorageCredentialCache(properties);
        StorageFileIoFactory factory = new StorageFileIoFactory(
                new StorageRuntimePolicy(properties, List.of(manager), activeCatalogs()), cache);

        CatalogEntity signed = catalog("cat-signed", aws("arn:aws:iam::1:role/r", locations));
        factory.catalogOptionsFor(signed, false);
        factory.catalogOptionsFor(signed, false);
        // 浏览一次目录会连开十几个文件，不缓存就是十几次 STS 调用
        assertEquals(1, sts.calls.get(), "同一个 catalog 的同一档票只该签一次");

        factory.catalogOptionsFor(signed, true);
        assertEquals(2, sts.calls.get(), "读写是两份授权，不能复用");

        // 静态转发档不缓存：管理 API 换过 catalog 凭据之后，服务端不该还拿旧钥匙
        FakeSts unused = new FakeSts();
        properties.getCredential().setProviders(List.of());
        DefaultStorageCredentialManager relay = new DefaultStorageCredentialManager(
                properties, cipher, List.of(new S3TokenCredentialProvider(properties, cipher, unused)));
        StorageCredentialCache relayCache = new StorageCredentialCache(properties);
        StorageFileIoFactory relayFactory = new StorageFileIoFactory(
                new StorageRuntimePolicy(properties, List.of(relay), activeCatalogs()), relayCache);
        AwsStorageConfigInfo noSts = new AwsStorageConfigInfo(
                List.of("s3://wh/db1/t1"), null, "arn:aws:iam::1:role/r", null, null, null, null,
                "us-east-1", null, null, true, null, null, null, null, null, null);
        CatalogEntity plain = catalog("cat-plain", noSts);
        relayFactory.catalogOptionsFor(plain, false);
        relayFactory.catalogOptionsFor(plain, false);

        assertEquals(0, unused.calls.get());
        assertEquals(0, relayCache.size(), "静态/不签档不进缓存");
    }

    // ------------------------------------------------------------------ 工具

    /** 把 provider 链配成 {@code [s3-token]} 并返回管理器。 */
    private DefaultStorageCredentialManager managerWith(FakeSts sts) {
        S3TokenCredentialProvider provider = new S3TokenCredentialProvider(properties, cipher, sts);
        properties.getCredential().setProviders(List.of(provider.name()));
        return new DefaultStorageCredentialManager(properties, cipher, List.of(provider));
    }

    private static CatalogRepository activeCatalogs() {
        CatalogRepository repository = org.mockito.Mockito.mock(CatalogRepository.class);
        org.mockito.Mockito.when(repository.activeCredentialVersion(org.mockito.Mockito.anyString()))
                .thenReturn(java.util.Optional.of(0));
        return repository;
    }

    private static CatalogEntity catalog(String id, AwsStorageConfigInfo storage) {
        CatalogEntity catalog = new CatalogEntity();
        catalog.setId(id);
        catalog.setPrefix(id);
        catalog.setStorageType("S3");
        catalog.setStorageConfig(storage);
        catalog.setWarehouse(storage.allowedLocations().get(0));
        return catalog;
    }

    private static AwsStorageConfigInfo aws(String roleArn, List<String> locations) {
        return new AwsStorageConfigInfo(locations, null, roleArn, null, null, null, null,
                "us-east-1", null, null, null, null, null, null, null, null, null);
    }

    /** 假 STS：记录最后一次命令与调用次数，返回固定寿命的会话。 */
    private static final class FakeSts implements AssumeRoleClient {

        private final AtomicReference<AssumeRoleCommand> last = new AtomicReference<>();

        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public StsSession assumeRole(AssumeRoleCommand command) {
            last.set(command);
            calls.incrementAndGet();
            return new StsSession("AKIA-SESSION", "SECRET-SESSION", "TOKEN-SESSION",
                    Instant.now().plus(Duration.ofSeconds(command.duration().toSeconds())));
        }
    }
}
