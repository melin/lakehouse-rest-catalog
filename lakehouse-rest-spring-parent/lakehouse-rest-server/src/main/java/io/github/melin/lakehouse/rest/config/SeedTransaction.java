// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.config;

import java.sql.SQLException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 两个副本同时读到空库时，唯一键冲突或死锁的一方必须在原事务回滚后重新读取整批配置。 */
@Component
@RequiredArgsConstructor
public class SeedTransaction {
    private final TransactionTemplate transactions;
    private final RealmSettings settings;

    public void run(Runnable seed) {
        // CONTROL 只维护域注册信息，不能用业务侧默认配置初始化目录、授权或敏感类型。
        if (settings.getMode() == RealmSettings.Mode.CONTROL) return;
        try {
            transactions.executeWithoutResult(status -> seed.run());
        } catch (DataAccessException conflict) {
            if (!(conflict.getMostSpecificCause() instanceof SQLException sql)
                    || !("23505".equals(sql.getSQLState()) || sql.getErrorCode() == 1062
                            || "40001".equals(sql.getSQLState()) || "40P01".equals(sql.getSQLState()))) {
                throw conflict;
            }
            // 只重试一次。持久性冲突和其他约束错误仍使启动失败。
            transactions.executeWithoutResult(status -> seed.run());
        }
    }
}
