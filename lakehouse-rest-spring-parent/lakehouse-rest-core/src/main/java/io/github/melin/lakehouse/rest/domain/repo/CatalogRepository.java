package io.github.melin.lakehouse.rest.domain.repo;

import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public interface CatalogRepository extends JpaRepository<CatalogEntity, String> {

    Optional<CatalogEntity> findByPrefix(String prefix);

    record CredentialTarget(CatalogEntity catalog, String tableId, String path) {}

    // 同一条语句确定目录、库和表的归属，避免在取票时读取整份 schema 和快照。
    @Query("select new io.github.melin.lakehouse.rest.domain.repo.CatalogRepository$CredentialTarget(c,t.id,t.path) "
            + "from CatalogEntity c join DatabaseEntity d on d.catalogId=c.id "
            + "join TableEntity t on t.catalogId=c.id and t.databaseId=d.id "
            + "where c.prefix=:prefix and c.catalogFormat='PAIMON' and d.name=:db and t.name=:tableName")
    Optional<CredentialTarget> findPaimonCredentialTarget(@Param("prefix") String prefix,
                                                         @Param("db") String database,
                                                         @Param("tableName") String tableName);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CatalogEntity c where c.prefix = :prefix")
    Optional<CatalogEntity> lockByPrefix(@Param("prefix") String prefix);

    // 只读 READ_COMMITTED 每条语句都能看到最新提交。复用当前连接，避免池满后所有请求互等第二条连接。
    // 写事务、默认或更高隔离级别仍使用独立事务，避免读到未提交修改或旧快照。
    default boolean activeCredentialVersion(String id, int version, long epoch) {
        // 没有外层事务时，单条标量查询本身读取已提交版本，不必额外开启和恢复只读事务。
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isSynchronizationActive()) {
            return matchesCredentialVersion(id, version, epoch);
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                && Integer.valueOf(Isolation.READ_COMMITTED.value()).equals(
                        TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())) {
            return matchesCredentialVersion(id, version, epoch);
        }
        return committedCredentialVersion(id, version, epoch);
    }

    @org.springframework.transaction.annotation.Transactional(readOnly = true,
            propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    default boolean committedCredentialVersion(String id, int version, long epoch) {
        return matchesCredentialVersion(id, version, epoch);
    }

    // 标量查询绕开持久化上下文中可能已经过期的目录实体。
    @Query("select count(c) > 0 from CatalogEntity c where c.id = :id and c.staticCredentialsDisabled = false"
            + " and c.entityVersion = :version and c.credentialEpoch = :epoch")
    boolean matchesCredentialVersion(@Param("id") String id, @Param("version") int version,
                                     @Param("epoch") long epoch);

    List<CatalogEntity> findAllByOrderByPrefixAsc();

    /**
     * 拿 catalog 行的写锁（{@code select ... for update}）。
     *
     * <p><b>用途只有一个：把「数一遍活跃批次」与「造一个新批次」之间的窗口关掉。</b>
     * 出批的配额检查是「先 count 再 create」，多副本下两台机器可以同时读到 {@code 1/2}
     * 然后各造一个批次，结果是 3 个——超额而不是重复执行，但既然要多副本部署，
     * 一次做对更省心。
     *
     * <p><b>锁的粒度是一个 catalog 的一次出批事务</b>（毫秒级），不是整轮扫描：
     * 调用方必须保证事务里没有外部调用，也不能把「遍历所有 catalog」包在同一个事务里，
     * 否则两台机器会在整轮扫描上互相排队。
     *
     * <p><b>锁顺序纪律：{@code catalog → policy/明细}。</b>所有同时碰这两类行的路径
     * （出批、立即优化、重试）都按这个顺序加锁，否则两条路径交叉持锁会死锁。
     * {@code TableOptimizationRepository#claim} 是 policy 行锁，排在后面对。
     *
     * <p>行不存在时返回空 {@link Optional}：catalog 刚被删掉是正常并发，
     * 调用方按「没什么可做的」处理即可，不必当成错误。
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CatalogEntity c where c.id = :id")
    Optional<CatalogEntity> lockById(@Param("id") String id);
}
