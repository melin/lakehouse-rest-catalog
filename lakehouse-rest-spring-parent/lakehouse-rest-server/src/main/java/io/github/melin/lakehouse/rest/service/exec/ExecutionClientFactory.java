package io.github.melin.lakehouse.rest.service.exec;

import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.ConfigBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.support.ClusterType;
import io.github.melin.lakehouse.rest.support.ProbeReason;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 按 catalog 取一个 fabric8 客户端：**缓存的、可关闭的、绝不回落到默认配置的**。
 *
 * <p>按目录、连接指纹复用。同一代只构建一次，构建、等待和关闭均不持有全局锁。
 * 缓存只保留客户端和指纹，不保留解密后的配置。淘汰时先停止借出，最后一个使用者负责关闭。
 *
 * <p><b>绝不允许「配置不全就回落到默认」。</b>fabric8 的老习惯是
 * {@code Config.autoConfigure()}：配置缺了就去找 {@code ~/.kube/config}，再不行用集群内
 * service account。多集群场景下这是**最危险的行为**——一个填错 {@code apiServer} 的 catalog
 * 会静默地把 Job 提交到服务端自己所在的集群，而界面上一切正常。因此这里只走显式路径，
 * 并在构建后用 {@link #verifyMasterUrl} 再断言一次：宁可抛异常，也不提交到别的地方。
 */
@Component
public class ExecutionClientFactory {

    private static final Logger log = LoggerFactory.getLogger(ExecutionClientFactory.class);

    private final int capacity;
    private final long timeoutNanos;
    private final LongSupplier ticker;
    private ScheduledExecutorService cleaner;
    private final AtomicLong leases = new AtomicLong();
    private final AtomicLong open = new AtomicLong();
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();
    private final AtomicLong buildErrors = new AtomicLong();
    private final AtomicLong closeErrors = new AtomicLong();
    private final AtomicLong idleEvictions = new AtomicLong();
    private final AtomicLong capacityEvictions = new AtomicLong();
    private final AtomicLong configEvictions = new AtomicLong();

    public ExecutionClientFactory() {
        this(new RestServerProperties());
    }

    @Autowired
    public ExecutionClientFactory(RestServerProperties properties) {
        this(properties.getExecutionClientCache(), System::nanoTime);
    }

    ExecutionClientFactory(RestServerProperties.ExecutionClientCache settings, LongSupplier ticker) {
        capacity = settings.getMaxEntries();
        var timeout = settings.getIdleTimeout();
        if (capacity < 1 || timeout == null || timeout.toMillis() < 1) {
            throw new IllegalArgumentException("execution-client-cache 要求 max-entries >= 1 且 idle-timeout >= 1ms");
        }
        timeoutNanos = timeout.toNanos();
        this.ticker = ticker;
    }

    public void bindTo(MeterRegistry registry) {
        String prefix = "lakehouse.execution.client.";
        registry.gauge(prefix + "capacity", this, f -> f.capacity);
        registry.gauge(prefix + "cached", this, ExecutionClientFactory::cachedClients);
        registry.gauge(prefix + "leases", leases);
        registry.gauge(prefix + "open", open);
        FunctionCounter.builder(prefix + "lookups", hits, AtomicLong::get).tag("result", "hit").register(registry);
        FunctionCounter.builder(prefix + "lookups", misses, AtomicLong::get).tag("result", "miss").register(registry);
        FunctionCounter.builder(prefix + "errors", buildErrors, AtomicLong::get).tag("phase", "build").register(registry);
        FunctionCounter.builder(prefix + "errors", closeErrors, AtomicLong::get).tag("phase", "close").register(registry);
        FunctionCounter.builder(prefix + "evictions", idleEvictions, AtomicLong::get).tag("reason", "idle").register(registry);
        FunctionCounter.builder(prefix + "evictions", capacityEvictions, AtomicLong::get).tag("reason", "capacity").register(registry);
        FunctionCounter.builder(prefix + "evictions", configEvictions, AtomicLong::get).tag("reason", "config").register(registry);
    }

    // 首次借用才启动，独立于可关闭的业务调度器。仅在 cache 锁内调用。
    private void startCleaner() {
        if (cleaner != null) return;
        cleaner = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "execution-client-cleaner");
            thread.setDaemon(true);
            return thread;
        });
        long period = Math.min(timeoutNanos, TimeUnit.MINUTES.toNanos(1));
        cleaner.scheduleWithFixedDelay(this::evictIdle, period, period, TimeUnit.NANOSECONDS);
    }

    private boolean expired(Cached entry, long now) {
        return entry.users == 0 && now - entry.idleSince >= timeoutNanos;
    }

    void evictIdle() {
        List<Cached> idle = new ArrayList<>();
        synchronized (cache) {
            long now = ticker.getAsLong();
            var entries = cache.values().iterator();
            while (entries.hasNext()) {
                Cached entry = entries.next();
                if (expired(entry, now)) {
                    entries.remove();
                    idleEvictions.incrementAndGet();
                    idle.add(retire(entry));
                }
            }
        }
        idle.forEach(this::dispose);
    }

    /**
     * 请求与连接超时。
     *
     * <p>调度循环是单线程的（{@code docs/table-optimization.md} §6），而 fabric8 的调用是同步阻塞的：
     * 一个卡住的集群会把**所有** catalog 的分派都拖住。10 秒是「够慢查询返回」与
     * 「不会拖垮整轮」之间的取舍；派发侧另有逐 catalog 的 try/catch 兜底。
     */
    private static final int TIMEOUT_MILLIS = 10_000;

    /** LRU：{@code accessOrder=true}，最久没用的在最前。 */
    private final LinkedHashMap<String, Cached> cache = new LinkedHashMap<>(16, 0.75f, true);

    private boolean stopped;

    private static final class Cached {
        final String catalogId;
        final String fingerprint;
        final CompletableFuture<KubernetesClient> ready = new CompletableFuture<>();
        // 以下字段只在 cache 锁内访问。构建者和等待者都算在途请求。
        long idleSince;
        int users;
        boolean retired;

        Cached(String catalogId, String fingerprint) {
            this.catalogId = catalogId;
            this.fingerprint = fingerprint;
        }
    }

    public final class Lease implements AutoCloseable {
        private final Cached entry;
        private final AtomicBoolean released = new AtomicBoolean();

        private Lease(Cached entry) {
            this.entry = entry;
        }

        public KubernetesClient client() {
            if (released.get()) throw new IllegalStateException("执行客户端已归还");
            return entry.ready.join();
        }

        @Override
        public void close() {
            if (!released.compareAndSet(false, true)) return;
            synchronized (cache) {
                leases.decrementAndGet();
                if (--entry.users != 0) return;
                if (!entry.retired) {
                    entry.idleSince = ticker.getAsLong();
                    return;
                }
            }
            dispose(entry);
        }
    }

    public Lease borrow(String catalogId, String fingerprint, Supplier<ResolvedCluster> resolver) {
        Cached entry;
        Cached removed = null;
        boolean creator;
        synchronized (cache) {
            if (stopped) throw new IllegalStateException("执行客户端工厂已关闭");
            startCleaner();
            entry = cache.get(catalogId);
            boolean stale = entry != null && expired(entry, ticker.getAsLong());
            creator = entry == null || stale || !entry.fingerprint.equals(fingerprint);
            if (creator) {
                entry = new Cached(catalogId, fingerprint);
                removed = cache.put(catalogId, entry);
                misses.incrementAndGet();
                if (removed != null) {
                    (stale ? idleEvictions : configEvictions).incrementAndGet();
                } else if (cache.size() > capacity) {
                    capacityEvictions.incrementAndGet();
                    removed = cache.remove(cache.keySet().iterator().next());
                }
                removed = retire(removed);
            } else {
                hits.incrementAndGet();
            }
            leases.incrementAndGet();
            entry.users++;
        }
        dispose(removed);
        Lease lease = new Lease(entry);
        try {
            if (creator) {
                KubernetesClient client = build(resolver.get());
                open.incrementAndGet();
                entry.ready.complete(client);
            } else {
                try {
                    entry.ready.join();
                } catch (CompletionException failure) {
                    if (failure.getCause() instanceof RuntimeException cause) throw cause;
                    throw failure;
                }
            }
            return lease;
        } catch (RuntimeException | Error failure) {
            if (creator) {
                synchronized (cache) {
                    buildErrors.incrementAndGet();
                    cache.remove(catalogId, entry);
                    entry.retired = true;
                }
                entry.ready.completeExceptionally(failure);
            }
            lease.close();
            throw failure;
        }
    }

    // 只移除提交前的那一代，避免迟到的通知关闭已按新配置构造的客户端。
    void invalidate(String catalogId, String fingerprint) {
        Cached removed;
        synchronized (cache) {
            Cached current = cache.get(catalogId);
            if (current == null || !current.fingerprint.equals(fingerprint)) return;
            configEvictions.incrementAndGet();
            removed = retire(cache.remove(catalogId));
        }
        dispose(removed);
    }

    private Cached retire(Cached entry) {
        if (entry == null) return null;
        entry.retired = true;
        return entry.users == 0 ? entry : null;
    }

    private void dispose(Cached entry) {
        if (entry != null && !entry.ready.isCompletedExceptionally()) {
            closeQuietly(entry.ready.join(), entry.catalogId);
        }
    }

    public int cachedClients() {
        synchronized (cache) {
            return cache.size();
        }
    }

    @PreDestroy
    public void closeAll() {
        List<Cached> idle = new ArrayList<>();
        synchronized (cache) {
            stopped = true;
            if (cleaner != null) cleaner.shutdown();
            for (Cached entry : cache.values()) {
                if (retire(entry) != null) idle.add(entry);
            }
            cache.clear();
        }
        idle.forEach(this::dispose);
    }

    // ------------------------------------------------------------------ 构建

    /**
     * 按类型构造客户端。三种身份各自只做一件事：把「怎么证明身份」交给一个
     * {@code OAuthTokenProvider}（EKS / AKS）或交给 kubeconfig（SELF_HOSTED）。
     */
    KubernetesClient build(ResolvedCluster cluster) {
        Config config = switch (cluster.type()) {
            case SELF_HOSTED -> fromKubeconfig(cluster);
            case EKS, AKS -> fromToken(cluster);
        };
        verifyMasterUrl(config, cluster);
        return new KubernetesClientBuilder().withConfig(config).build();
    }

    /** 自建集群：kubeconfig 是唯一入口（不提供手填 apiServer + token + CA 三个框）。 */
    private Config fromKubeconfig(ResolvedCluster cluster) {
        if (cluster.kubeconfig() == null || cluster.kubeconfig().isBlank()) {
            throw ExecutionProbeException.of(ProbeReason.CREDENTIAL_UNAVAILABLE,
                    "SELF_HOSTED 的执行集群没有 kubeconfig", "在「连接」一段粘贴 kubeconfig 并选一个 context");
        }
        Config base;
        try {
            base = Config.fromKubeconfig(cluster.contextName(), cluster.kubeconfig(), null);
        } catch (RuntimeException malformed) {
            throw new ExecutionProbeException(ProbeReason.CREDENTIAL_UNAVAILABLE,
                    "kubeconfig 无法解析出 context " + cluster.contextName() + "：" + malformed.getMessage(),
                    "重新粘贴 kubeconfig 并选一个「可用」的 context", malformed);
        }
        ConfigBuilder builder = new ConfigBuilder(base)
                .withNamespace(cluster.namespace())
                .withRequestTimeout(TIMEOUT_MILLIS)
                .withConnectionTimeout(TIMEOUT_MILLIS)
                // 显式关掉回落：缺什么就报错，不去找 ~/.kube/config 或集群内 service account
                .withAutoConfigure(false);
        applyCa(builder, cluster);
        return builder.build();
    }

    /** EKS / AKS：显式造一份 Config，认证用一个现取令牌的回调。 */
    private Config fromToken(ResolvedCluster cluster) {
        ResolvedCluster.Auth auth = cluster.auth();
        ConfigBuilder builder = new ConfigBuilder()
                .withMasterUrl(cluster.apiServer())
                .withNamespace(cluster.namespace())
                .withRequestTimeout(TIMEOUT_MILLIS)
                .withConnectionTimeout(TIMEOUT_MILLIS)
                .withAutoConfigure(false)
                .withTrustCerts(false);
        applyCa(builder, cluster);
        if (cluster.type() == ClusterType.EKS) {
            builder.withOauthTokenProvider(new AwsEksTokenProvider(auth.region(), auth.clusterName(),
                    auth.accessKeyId(), auth.secretAccessKey(), auth.sessionToken()));
        } else {
            builder.withOauthTokenProvider(new AzureAksTokenProvider(
                    AzureAksTokenProvider.Authority.of(auth.authority()), auth.tenantId(), auth.clientId(),
                    auth.clientSecret(), auth.scope()));
        }
        return builder.build();
    }

    /**
     * 填 CA。空的含义是「用 JVM 信任库」，而不是「不校验」——{@code trustCerts=true}
     * 只应该出现在显式勾了「跳过证书校验」的部署里，本设计不提供这个开关。
     */
    private void applyCa(ConfigBuilder builder, ResolvedCluster cluster) {
        String pem = cluster.caCertPem();
        if (pem != null && !pem.isBlank()) {
            // fabric8 的 caCertData 要的是 base64 后的 PEM（与 kubeconfig 的 *-data 字段同形）
            builder.withCaCertData(Base64.getEncoder()
                    .encodeToString(pem.getBytes(StandardCharsets.UTF_8)));
        }
    }

    /**
     * 断言「客户端真的指向你配的那个 apiserver」。
     *
     * <p>这是 §11.2 那条「绝不回落」的最后一道闸：{@code autoConfigure} 已经被关掉，
     * 但那是一个库内行为，升级 fabric8 时可能变。真正要守的事实只有一句——
     * 提交出去的请求不能落在另一个集群上。它值得一次字符串比较。
     */
    private void verifyMasterUrl(Config config, ResolvedCluster cluster) {
        String actual = normalize(config.getMasterUrl());
        String expected = normalize(cluster.apiServer());
        if (!expected.equals(actual)) {
            throw new IllegalStateException("refusing to use an execution client whose master URL is "
                    + config.getMasterUrl() + " while the catalog is configured for " + cluster.apiServer()
                    + " (fabric8 auto-configuration fallback?)");
        }
    }

    private static String normalize(String url) {
        if (url == null) {
            return "";
        }
        String trimmed = url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private void closeQuietly(KubernetesClient client, String catalogId) {
        try {
            client.close();
            open.decrementAndGet();
        } catch (RuntimeException failure) {
            closeErrors.incrementAndGet();
            log.warn("cannot close the execution client of catalog {}: {}", catalogId, failure.getMessage());
        }
    }

    /** 供测试检查「有没有残留」：名字带出来方便断言失败时看。 */
    List<String> cachedCatalogIds() {
        synchronized (cache) {
            return new ArrayList<>(cache.keySet());
        }
    }
}
