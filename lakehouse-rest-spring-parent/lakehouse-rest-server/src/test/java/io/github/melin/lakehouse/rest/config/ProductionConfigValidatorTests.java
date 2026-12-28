// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

class ProductionConfigValidatorTests {

    private final ProductionConfigValidator validator = new ProductionConfigValidator();

    private static final List<String> REQUIRED = List.of(
            "LAKEHOUSE_DB_URL",
            "LAKEHOUSE_DB_USERNAME",
            "LAKEHOUSE_DB_PASSWORD",
            "LAKEHOUSE_ACCESS_TOKEN_SIGNING_KEY",
            "LAKEHOUSE_ACCESS_TOKEN_SIGNING_KEY_ID",
            "LAKEHOUSE_CONSOLE_ADMIN_PASSWORD",
            "LAKEHOUSE_CONSOLE_ADMIN_PRINCIPAL",
            "LAKEHOUSE_STORAGE_CREDENTIAL_SECRET_KEY");

    @Test
    void prodWithAllVariablesPasses() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        REQUIRED.forEach(name -> env.setProperty(name, "value"));

        assertThatCode(() -> validator.postProcessEnvironment(env, new SpringApplication()))
                .doesNotThrowAnyException();
    }

    @Test
    void prodWithMissingVariableFailsNamingIt() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        REQUIRED.forEach(name -> env.setProperty(name, "value"));
        env.setProperty("LAKEHOUSE_ACCESS_TOKEN_SIGNING_KEY", "");

        assertThatThrownBy(() -> validator.postProcessEnvironment(env, new SpringApplication()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("LAKEHOUSE_ACCESS_TOKEN_SIGNING_KEY")
                .hasMessageNotContaining("LAKEHOUSE_DB_URL");
    }

    @Test
    void nonProdProfilesAreNotValidated() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("h2");

        assertThatCode(() -> validator.postProcessEnvironment(env, new SpringApplication()))
                .doesNotThrowAnyException();
    }
}
