package io.github.melin.lakehouse.rest.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties("lakehouse.realm")
public class RealmSettings {
    public enum Mode { SINGLE, CONTROL, MEMBER }

    /** 仅对 MEMBER 请求审计启用同步合并，默认保留逐行写入。 */
    private boolean batchAudit;
    private Mode mode = Mode.SINGLE;
    private java.util.Set<String> memberTargets = java.util.Set.of();
    private String key;
    private String gatewayHost;
    private String gatewaySecret;
    private String operatorToken;
    private String registryUrl;
    private String registryUsername;
    private String registryPassword;
}
