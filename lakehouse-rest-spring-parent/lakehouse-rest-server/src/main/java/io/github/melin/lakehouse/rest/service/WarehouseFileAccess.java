// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.support.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 仓库根包含多张表和未登记文件，不能用单表的权限推断物理路径可见性。 */
@Component
@RequiredArgsConstructor
public class WarehouseFileAccess {
    private final RestServerProperties properties;
    private final AuthorizationService authorization;

    private boolean authenticatedAdmin() {
        // 开放调试模式也可填写主体名，只有认证拦截器实际验证过的身份才能浏览。
        return RequestContext.authenticated() && authorization.isServiceAdmin(RequestContext.principal());
    }

    public boolean available() {
        return properties.getFileBrowser().isEnabled() && authenticatedAdmin();
    }

    public void requireAdmin() {
        if (!authenticatedAdmin()) {
            throw ApiException.forbidden("Warehouse file access requires an authenticated service administrator");
        }
    }
}
