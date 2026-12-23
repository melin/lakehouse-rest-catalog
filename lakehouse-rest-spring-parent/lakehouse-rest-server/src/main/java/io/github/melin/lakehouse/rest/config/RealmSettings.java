package io.github.melin.lakehouse.rest.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties("lakehouse.realm")
public class RealmSettings {
    public enum Mode { SINGLE, CONTROL, MEMBER }

    private Mode mode = Mode.SINGLE;
    private String key;
    private String gatewayHost;
    private String gatewaySecret;
    private String operatorToken;
    private String registryUrl;
    private String registryUsername;
    private String registryPassword;
}
