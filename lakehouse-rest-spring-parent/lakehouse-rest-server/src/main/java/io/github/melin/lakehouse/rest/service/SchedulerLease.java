// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RealmTasks;
import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.config.RealmContext;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.domain.repo.SchedulerLeaseRepository;
import io.github.melin.lakehouse.rest.support.DatabaseClock;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

/**
 * 调度通道租约：多副本部署下「这一拍该不该由我来跑」的唯一判据。
 *
 * <p>设计见 {@code docs/lease-fencing-idempotency-design.md}。这里实现它的前两层：
 * 租约（互斥）与 fencing（代数）；第三层「外部副作用幂等」在 k8s 提交的确定性命名上
 * 与 {@code SideEffectOutbox} 里。
 *
 * <p><b>它不再是「降噪」而是第一道闸门。</b>上一版的正确性全靠各处条件更新兜底，
 * 租约只在抢不到时少跑一次；现在租约本身要保证三件事（三条不变量）：
 *
 * <ul>
 *   <li><b>时间只在数据库</b>（I1）：比较的两端都由 {@link DatabaseClock} 产生。
 *       用 JVM 时钟时，NTP 回拨会让租约永不过期、步进会让它提前过期，而这两种
 *       都不报错——只在某个晚上表现为「同一张表被合了两遍」。</li>
 *   <li><b>owner 每次执行唯一</b>（I2）：{@code hostname/pid#run}。固定 owner 在
 *       「线程池允许重叠」时形同虚设：两个执行体都满足 {@code owner = :me}，
 *       两条续租都返回 1，互斥等于没有。</li>
 *   <li><b>续租是 CAS，失败即停</b>（I3）：执行期间独立心跳续租，返回 0 行就是
 *       「我已经不是持有者」，业务必须协作式停下，不再写结果。</li>
 * </ul>
 *
 * <p><b>一次执行一凭据，而不是一个通道一个常驻持有者。</b>这不是风格选择：
 * 常驻持有者 + 固定 owner 恰好就是 I2 要修的那个 bug。因此 {@link #acquire} 每次
 * 生成新的 {@code run}，{@link Lease#close()} 立刻让出（{@code expires_at = 0}），
 * 下一次执行再抢（{@code fencing_token} +1）。代价是「每拍一次 acquire + 一次 release」
 * 两条语句，换来的是「同一个通道在同一时刻只有一个执行体在跑」这件事真的成立。
 *
 * <p><b>五个通道而不是一个。</b>优化出批与提交是分钟级 / 十秒级、血缘清理是日级、
 * 敏感识别的调度与提交各是一个阶段。合成一个会让「扫描卡在某个慢 catalog 上」
 * 把提交也堵住，也会让「停掉优化扫描」变成一件说不清影响面的事。
 */
@Component
@RequiredArgsConstructor
public class SchedulerLease {
    private final RealmTasks realmTasks;

    private static final Logger log = LoggerFactory.getLogger(SchedulerLease.class);

    /** 出批通道：{@code OptimizationDispatcher#scan}。 */
    public static final String CHANNEL_SCAN = "optimization.scan";
    /** 提交与回收通道：{@code OptimizationDispatcher#submitPending} / {@code reapStaleSubmissions}。 */
    public static final String CHANNEL_DISPATCH = "optimization.dispatch";
    /** 血缘清理通道：{@code LineageRetentionJob#purgeExpiredRuns}。 */
    public static final String CHANNEL_LINEAGE = "lineage.cleanup";

    /**
     * 敏感识别调度通道：{@code SensitivityScheduleDispatcher#tick}。
     *
     * <p><b>名字必须是 {@code sensitivity.scan}，不能叫 {@code scan}。</b>上面那个
     * {@link #CHANNEL_SCAN} 叫 {@code optimization.scan}，但它**不是扫描**——它是表优化
     * 「哪些表该入批」的出批节拍。两件事共用一个名字之后，「停掉优化扫描」会变成
     * 一件说不清影响面的事（设计稿 §5.6.3 的 blockquote 专门记了这个坑）。
     */
    public static final String CHANNEL_SENSITIVITY_SCAN = "sensitivity.scan";

    /**
     * 敏感识别提交通道：{@code SensitivityScanner#submitPending} / {@code reapStaleSubmissions}
     * （设计稿 §5.6.3）。
     *
     * <p>与调度通道分开，是因为它们是两个阶段：{@code sensitivity.scan} 决定「这一拍谁去读
     * 调度表并发起扫描」（A 路线在这一步就把扫描跑掉了），{@code sensitivity.dispatch}
     * 决定「谁去把 {@code PENDING} 提交成 Job」。只做第一个的话，B 路线下每台实例都会
     * 各自提交一遍同一批 {@code PENDING} 扫描——多副本下最典型的重复任务。
     */
    public static final String CHANNEL_SENSITIVITY_DISPATCH = "sensitivity.dispatch";

    /**
     * 外部副作用（outbox）投递通道：{@code SideEffectOutboxDispatcher#tick}。
     *
     * <p>它也要单写者：投递是「至少一次」语义（失败会退避重排），两个实例同时投递
     * 同一条虽然靠下游幂等能兜住，但会白白放大外部调用量。
     */
    public static final String CHANNEL_OUTBOX = "side-effect.dispatch";
    public static final String CHANNEL_QUALITY = "quality.profile";

    /**
     * 通道清单。新增 {@code @Scheduled} 必须在这里登记——没登记就没人给它让路，
     * 多副本下每一台都会跑同一件事（{@code docs/optimization-multi-instance-design.md} §5.6）。
     */
    private static final List<String> CHANNELS = List.of(CHANNEL_SCAN, CHANNEL_DISPATCH,
            CHANNEL_LINEAGE, CHANNEL_SENSITIVITY_SCAN, CHANNEL_SENSITIVITY_DISPATCH,
            CHANNEL_OUTBOX, CHANNEL_QUALITY);

    /** TTL 下限：节拍调得再快，租约也不该短于 30 秒——否则网络抖动就能造成双持有。 */
    private static final Duration MIN_TTL = Duration.ofSeconds(30);

    /**
     * 血缘清理的 TTL。
     *
     * <p>cron 是日级，执行本身是分钟级，因此这里不需要「3 × 节拍」那条规则；
     * 取 1 小时既覆盖了「一次清理比预期慢」，也不至于让强杀之后的接管等到第二天。
     */
    private static final Duration LINEAGE_TTL = Duration.ofHours(1);

    /** 心跳下限：TTL 只有 30 秒时，续租间隔不该细到毫秒级（那只是多打数据库）。 */
    private static final long MIN_HEARTBEAT_MILLIS = 2_000L;

    private final SchedulerLeaseRepository repository;
    private final RestServerProperties properties;
    private final DatabaseClock dbClock;
    private final Optional<CatalogMetrics> metrics;

    /** 本实例标识：{@code hostname/pid}。同一个 Pod 内重启时可能复用。 */
    private final String instanceId = resolveInstanceId();

    /** 正在持有的租约：{@code 通道 → 当前执行}。停机时只让出这些——不碰别人的租约。 */
    private final Map<String, Lease> held = new ConcurrentHashMap<>();
    private boolean stopping;

    /** 通道行是否已经补齐。没补齐时每个节拍都会再试一次（建表脚本可能还没来得及执行）。 */
    private volatile boolean rowsEnsured;

    /** 心跳线程池：只跑续租，**绝不碰业务状态**（心跳里出现第二个仓储就是错的）。 */
    private ScheduledExecutorService heartbeatPool;

    /**
     * 启动时补齐全部通道行，并打印通道清单。
     *
     * <p>为什么要「补齐」而不是写进 DDL 的种子数据：{@code sql/schema-mysql.sql}
     * 是从实体生成的产物，写进去会在下次生成时丢失。两个实例同时启动时其中一个会撞主键
     * （{@link DataIntegrityViolationException}），吞掉即可——行存在就是目的。
     *
     * <p><b>失败不阻塞启动。</b>表还不存在时（例如升级时「先滚镜像、后执行 DDL」）
     * 这里只记 ERROR，第一次节拍会再试一次：调度不该因为一张辅助表缺失而停摆，
     * 但也不该让整个服务端起不来。
     */
    @PostConstruct
    void ensureRows() {
        ensureRowsQuietly("startup");
    }

    private synchronized void ensureRowsQuietly(String when) {
        if (rowsEnsured) {
            return;
        }
        try {
            long now = dbClock.nowMillisOrLocal();
            for (String channel : CHANNELS) {
                if (repository.existsById(channel)) {
                    continue;
                }
                try {
                    repository.insertChannel(channel, now);
                } catch (DataIntegrityViolationException race) {
                    // 另一个实例同时也建了这一行：结果相同，不必处理
                    log.debug("scheduler lease channel {} was created by another instance", channel);
                }
            }
            rowsEnsured = true;
            log.info("scheduler lease channels {} on instance {}", CHANNELS, instanceId);
        } catch (RuntimeException exception) {
            log.error("cannot prepare scheduler lease rows ({}), will retry on the next tick."
                    + " Make sure sql/schema-mysql.sql has been applied: {}", when, exception.getMessage());
        }
    }

    /**
     * 抢一次执行的资格，返回凭据（{@link Lease}）。
     *
     * <p>返回的凭据**不会为 {@code null}**：没抢到时 {@link Lease#held()} 为 {@code false}，
     * 调用方按「本拍早退」处理。这样调用方可以用 try-with-resources 包住业务体，
     * 让「让出」不依赖每个分支都记得写 release。
     *
     * <p><b>抢不到不是错误。</b>多副本的常态就是「一半的拍次不由我跑」，因此这里只记
     * debug，不打 WARN。
     *
     * <p>取不到数据库时间时也按「抢不到」处理：此时既不能判断是否过期、也不能写到期时刻，
     * 唯一的正确选择是这一拍不跑（下一拍再试）。
     */
    public Lease acquire(String channel) {
        RealmContext current;
        try {
            current = realmTasks.active();
        } catch (RuntimeException unavailable) {
            return new Lease(channel, null, ttl(channel));
        }
        if (!rowsEnsured) {
            ensureRowsQuietly("first tick");
        }
        Duration ttl = ttl(channel);
        // 只用单调时间限制本地执行，数据库仍是跨实例租约的唯一时间源。
        long started = System.nanoTime();
        long now;
        try {
            now = dbClock.nowMillis();
        } catch (RuntimeException exception) {
            log.warn("cannot read database time, skip {} this round: {}", channel, exception.getMessage());
            return new Lease(channel, null, ttl);
        }
        // 每次执行一个 run：这是 I2 的全部内容。同机两个执行体拿到两个不同的 owner，
        // 于是「owner = :me 且未过期」对其中只有一个成立
        // 容器重启后 Pod 名与 PID 都可能复用，owner 的随机段不能依赖进程序号。
        String owner = current.managed() ? current.namespace() + "#" + UUID.randomUUID()
                : instanceId + "#" + UUID.randomUUID();
        long expires = now + ttl.toMillis();
        int rows;
        try {
            rows = repository.acquire(channel, owner, now, expires);
        } catch (RuntimeException exception) {
            log.error("cannot acquire scheduler lease {}: {}", channel, exception.getMessage());
            return new Lease(channel, null, ttl);
        }
        if (rows != 1) {
            return new Lease(channel, null, ttl);
        }
        Lease lease = new Lease(channel, owner, ttl);
        lease.realm = current;
        lease.lastConfirmed = started;
        if (lease.lost()) {
            lease.close();
            return new Lease(channel, null, ttl);
        }
        synchronized (this) {
            if (stopping) {
                lease.close();
                return new Lease(channel, null, ttl);
            }
            held.put(channel, lease);
            lease.startHeartbeat();
        }
        log.debug("acquired scheduler lease {} for {} (until {})", channel, owner, expires);
        if (current.managed() && RequestContext.boundRealm().isEmpty()) {
            realmTasks.bindWorker(current);
            lease.worker = Thread.currentThread();
        }
        return lease;
    }

    /**
     * 提交租约的 TTL（批次级 {@code claim_expires_at}）。
     *
     * <p>与通道租约同一个推导规则「3 × 节拍且 ≥ 30 秒」：节拍 10 秒 → 30 秒。
     * 这个值决定「提交中的批次多久之后可以被别人接管」，不能配得比一次
     * {@code submit()} 的实际耗时还短（k8s API 慢的时候会误判），也不能配得接近
     * Job 的清理 TTL（那会让「重投必然命中同名 Job」这条安全前提失效）。
     */
    public Duration submissionLeaseTtl() {
        Duration interval = properties.getOptimization().getDispatchInterval().multipliedBy(3);
        return interval.compareTo(MIN_TTL) < 0 ? MIN_TTL : interval;
    }

    /**
     * 扫描提交的租约 TTL（批次级 {@code claim_expires_at}）。
     *
     * <p>与优化批次那条同一条推导规则「3 × 节拍且 ≥ 30 秒」，只是节拍取的是敏感识别的
     * 提交节拍：它决定「提交中的扫描多久之后可以被别的实例接管」。两处**不能共用同一个
     * 常量**——两边的节拍可以各自调，共用会让「把扫描提交间隔调成 30 秒」
     * 意外地把优化批次的回收窗口也缩短一半。
     */
    public Duration sensitivitySubmissionLeaseTtl() {
        Duration interval = properties.getSensitivity().getSchedule().getDispatchInterval()
                .multipliedBy(3);
        return interval.compareTo(MIN_TTL) < 0 ? MIN_TTL : interval;
    }

    /**
     * 本实例标识，落进批次表的 {@code claim_owner}，排查时能认出是哪台机器卡住的。
     *
     * <p>这里刻意**不带 {@code #run}**：{@code claim_owner} 回答「哪台机器的哪次提交」，
     * 而「是不是同一代」由 {@code claim_attempt} 判定（fencing）。租约的 owner 才需要
     * 每次执行唯一，因为它的续租是 `owner = :me` 直接当条件。
     */
    public String instanceId() {
        return instanceId;
    }

    /** 所有登记过的通道名（只读，供启动日志与静态校验脚本对照）。 */
    public static List<String> channels() {
        return CHANNELS;
    }

    /**
     * 停机时让出全部租约，让滚动发布不空窗。
     *
     * <p><b>强杀时这里不会执行</b>（{@code kill -9} / OOMKilled / 节点宕机），
     * 接管就要等一个 TTL：dispatch 30 秒、scan 3 分钟、lineage 1 小时。
     * 那是时延，不是重复执行——到期之后接管拿到的是 fence + 1 的新一代。
     */
    @PreDestroy
    synchronized void releaseAll() {
        stopping = true;
        Map.copyOf(held).values().forEach(Lease::close);
        if (heartbeatPool != null) {
            heartbeatPool.shutdownNow();
        }
    }

    /**
     * 通道 TTL：{@code 3 ×} 节拍（下限 30 秒）。
     *
     * <p>按节拍派生而不是单独一个配置键：两个数必须同步，而「改了节拍忘了改 TTL」
     * 的表现是「每拍都换人」——不报错，只是白跑。派生之后没有漂移的余地。
     * 心跳间隔取 {@code TTL / 3}，因此「一次 GC 停顿 + 一次网络抖动」仍有余量。
     */
    Duration ttl(String channel) {
        if (CHANNEL_LINEAGE.equals(channel)) {
            return LINEAGE_TTL;
        }
        Duration interval = switch (channel) {
            case CHANNEL_QUALITY -> Duration.ofSeconds(30);
            case CHANNEL_SCAN -> properties.getOptimization().getScanInterval();
            // 敏感识别的调度节拍是分钟级（cron 的最小粒度），提交节拍是十秒级（决定用户
            // 看到多久的延迟）——两个通道各自按自己的节拍派生，与表优化那两个一一对应
            case CHANNEL_SENSITIVITY_SCAN -> properties.getSensitivity().getSchedule().getTick();
            case CHANNEL_SENSITIVITY_DISPATCH ->
                    properties.getSensitivity().getSchedule().getDispatchInterval();
            // outbox 投递与优化提交同一量级：它决定「事件落库后多久被送出去」，
            // 也是「一条 NEW 记录最晚多久被看见」的上限
            case CHANNEL_OUTBOX -> properties.getOptimization().getDispatchInterval();
            default -> properties.getOptimization().getDispatchInterval();
        };
        Duration threeTicks = interval.multipliedBy(3);
        return threeTicks.compareTo(MIN_TTL) < 0 ? MIN_TTL : threeTicks;
    }

    private synchronized ScheduledExecutorService heartbeatPool() {
        if (heartbeatPool == null) {
            heartbeatPool = Executors.newScheduledThreadPool(2, runnable -> {
                Thread thread = new Thread(runnable, "scheduler-lease-heartbeat");
                thread.setDaemon(true);
                return thread;
            });
        }
        return heartbeatPool;
    }

    /**
     * 实例标识 = {@code HOSTNAME/pid}。
     *
     * <p>优先读 {@code HOSTNAME} 环境变量：k8s 会注入 Pod 名，而在容器里
     * {@code InetAddress.getLocalHost()} 有时要等 DNS 超时、有时拿到的是一串随机名。
     * 同一主机的进程以 pid 区分。每次获取另加随机标识，避免重启后复用 owner。
     */
    private static String resolveInstanceId() {
        String host = System.getenv("HOSTNAME");
        if (host == null || host.isBlank()) {
            try {
                host = InetAddress.getLocalHost().getHostName();
            } catch (Exception ignored) {
                // 取不到主机名不影响功能：pid 在同一台机器上仍然唯一
                host = "unknown-host";
            }
        }
        String suffix = "/" + ProcessHandle.current().pid();
        int maxHost = 128 - 37 - suffix.length();
        return host.substring(0, Math.min(host.length(), maxHost)) + suffix;
    }

    /**
     * 一次执行的租约凭据。
     *
     * <p>用凭据而不是「通道 → 布尔」的原因：同一个通道在同一台机器上可能同时有两个
     * 执行体（线程池重叠、手动触发与定时触发撞车），它们必须拿到**不同的** owner，
     * 否则两个都续租成功、两个都往下跑。
     *
     * <p>正常路径用 try-with-resources：
     * <pre>{@code
     * try (SchedulerLease.Lease scope = lease.acquire(SchedulerLease.CHANNEL_SCAN)) {
     *     if (!scope.held()) {
     *         return;
     *     }
     *     for (X x : due) {
     *         if (scope.lost()) {
     *             break;   // 已失去租约：不再写任何结果
     *         }
     *         ...
     *     }
     * }
     * }</pre>
     */
    public final class Lease implements AutoCloseable {

        private final String channel;
        /** 本次执行的 owner；{@code null} 表示没抢到。 */
        private final String owner;
        private final Duration ttl;
        private final AtomicBoolean lost = new AtomicBoolean();
        private RealmContext realm;
        private Thread worker;
        private volatile long lastConfirmed;
        private volatile ScheduledFuture<?> heartbeat;

        private Lease(String channel, String owner, Duration ttl) {
            this.channel = channel;
            this.owner = owner;
            this.ttl = ttl;
        }

        public String channel() {
            return channel;
        }

        /** 本次执行的 owner（{@code hostname/pid#run}）；没抢到时为 {@code null}。 */
        public String owner() {
            return owner;
        }

        /** 是否拿到了租约。{@code false} 时调用方应整拍早退，并把它当成常态。 */
        public boolean held() {
            return owner != null && !lost();
        }

        /**
         * 是否已经失去租约。
         *
         * <p>续租失败、执行暂停超过确认窗口或关闭后永久失效，恢复必须重新抢占。
         *
         * <p>业务循环要逐项检查它：`lost` 之后再写结果就是「旧代覆盖新代」，
         * 而那正是 fencing 存在的理由。它挡不住<b>已经发生</b>的外部副作用，
         * 那由第三层（outbox / 确定性命名）兜。
         */
        public boolean lost() {
            if (realm != null && realm.managed() && !lost.get()) {
                try {
                    if (!realm.equals(realmTasks.active())) invalidate("realm_changed");
                } catch (RuntimeException unavailable) {
                    invalidate("realm_unavailable");
                }
            }
            if (owner != null && !lost.get()
                    && System.nanoTime() - lastConfirmed >= ttl.toNanos()) {
                invalidate("timeout");
            }
            return lost.get();
        }

        private void invalidate(String reason) {
            if (lost.compareAndSet(false, true)) {
                cancelHeartbeat();
                metrics.ifPresent(m -> m.leaseLost(channel, reason));
                log.warn("scheduler lease lost channel={} reason={} owner={}", channel, reason, owner);
            }
        }

        /** 心跳间隔：{@code TTL / 3}，且不低于 2 秒（{@code MIN_HEARTBEAT_MILLIS}）。 */
        long heartbeatMillis() {
            return Math.max(MIN_HEARTBEAT_MILLIS, ttl.toMillis() / 3);
        }

        private void startHeartbeat() {
            long interval = heartbeatMillis();
            heartbeat = heartbeatPool().scheduleAtFixedRate(this::beat, interval, interval,
                    TimeUnit.MILLISECONDS);
        }

        /**
         * 续租一次。返回 0 行 = 我已经不是持有者。
         *
         * <p><b>不重试</b>：重试只是在确认自己已经出局；真正的恢复路径是下一次执行重新 acquire。
         */
        private void beat() {
            if (!held()) return;
            long started = System.nanoTime();
            try {
                long now = dbClock.nowMillis();
                if (lost()) return;
                int rows = repository.renew(channel, owner, now, now + ttl.toMillis());
                if (rows != 1) {
                    invalidate("owner_changed_or_expired");
                } else if (!lost()) {
                    lastConfirmed = started;
                }
            } catch (RuntimeException exception) {
                invalidate("renewal_error");
                log.warn("scheduler lease renewal failed channel={} error={}",
                        channel, exception.getClass().getSimpleName());
            }
        }

        private void cancelHeartbeat() {
            ScheduledFuture<?> future = heartbeat;
            if (future != null) {
                future.cancel(false);
            }
        }

        /**
         * 让出：{@code expires_at = 0}（等价于「立刻可被抢」），不删行。
         *
         * <p><b>删行会让 fence 归零</b>：新一代又从 1 开始，旧代手里的 token 恰好对得上；
         * 而且删行会和并发的 acquire 抢主键。置 0 就够。
         */
        @Override
        public void close() {
            if (worker == Thread.currentThread()) {
                RequestContext.clear();
                worker = null;
            }
            lost.set(true);
            cancelHeartbeat();
            if (owner == null) {
                return;
            }
            held.remove(channel, this);
            try {
                repository.release(channel, owner, dbClock.nowMillisOrLocal());
            } catch (RuntimeException exception) {
                // 让不出只是「等一个 TTL」，不影响正确性；但要在日志里留痕，
                // 否则「为什么这个通道每拍都换人」只能靠猜
                log.warn("cannot release scheduler lease {} ({}): {}", channel, owner, exception.getMessage());
            }
        }
    }
}
