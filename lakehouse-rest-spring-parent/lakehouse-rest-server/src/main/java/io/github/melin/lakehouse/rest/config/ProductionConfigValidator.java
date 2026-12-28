// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.config;

import java.util.Arrays;
import java.util.List;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;

/**
 * 生产 profile 的必填环境变量校验，在任何 bean（含数据源）创建之前执行。
 *
 * <p>为什么不用 YAML 的 {@code ${VAR:?msg}}：这些值多数是 {@code @ConfigurationProperties}
 * 的懒绑定字段，缺变量时 Binder 会把占位符原样当字符串注入，进程照常启动——签名密钥
 * 变成一段固定的、所有人都知道的字符串，比空密钥更危险。生产必须 fail-fast。
 *
 * <p>只校验 {@code prod} profile；默认配置与 h2 本地实例不受影响。
 */
public class ProductionConfigValidator implements EnvironmentPostProcessor {

    private static final String PROD_PROFILE = "prod";

    /** 缺一项就可能退回弱口令 / 固定密钥 / 默认管理员主体的变量。 */
    private static final List<String> REQUIRED = List.of(
            "LAKEHOUSE_DB_URL",
            "LAKEHOUSE_DB_USERNAME",
            "LAKEHOUSE_DB_PASSWORD",
            "LAKEHOUSE_ACCESS_TOKEN_SIGNING_KEY",
            "LAKEHOUSE_ACCESS_TOKEN_SIGNING_KEY_ID",
            "LAKEHOUSE_CONSOLE_ADMIN_PASSWORD",
            "LAKEHOUSE_CONSOLE_ADMIN_PRINCIPAL",
            "LAKEHOUSE_STORAGE_CREDENTIAL_SECRET_KEY");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!isProd(environment)) {
            return;
        }
        List<String> missing = REQUIRED.stream()
                .filter(name -> isBlank(environment.getProperty(name)))
                .toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("prod profile 缺少必填环境变量：" + String.join(", ", missing)
                    + "。请参考 README「生产部署（prod profile）」一节注入；不要退回默认配置里的弱口令或空密钥。");
        }
    }

    private static boolean isProd(Environment environment) {
        return Arrays.stream(environment.getActiveProfiles()).anyMatch(PROD_PROFILE::equals);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
