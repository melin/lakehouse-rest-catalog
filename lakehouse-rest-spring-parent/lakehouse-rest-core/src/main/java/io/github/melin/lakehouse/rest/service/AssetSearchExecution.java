package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.support.ApiException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 先公平排队，再开启只读事务，避免大目录搜索占满连接池。 */
@Component
public class AssetSearchExecution {
    private final Semaphore permits;
    private final TransactionTemplate transaction;

    public AssetSearchExecution(PlatformTransactionManager manager,
                                @Value("${spring.datasource.hikari.maximum-pool-size:10}") int poolSize,
                                @Value("${lakehouse.rest.search.max-concurrent:0}") int limit) {
        if (limit < 0) throw new IllegalArgumentException("search.max-concurrent must be non-negative");
        int size = limit == 0 ? Math.max(1, poolSize / 2) : Math.min(poolSize, limit);
        permits = new Semaphore(size, true);
        transaction = new TransactionTemplate(manager);
        transaction.setReadOnly(true);
    }

    protected boolean acquirePermit() throws InterruptedException {
        return permits.tryAcquire(30, TimeUnit.SECONDS);
    }

    public <T> T read(Supplier<T> operation) {
        try {
            if (!acquirePermit()) {
                throw new ApiException(503, null, null, "Asset search is busy, retry later");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ApiException(503, null, null, "Asset search interrupted");
        }
        try {
            return transaction.execute(status -> operation.get());
        } finally {
            permits.release();
        }
    }
}
