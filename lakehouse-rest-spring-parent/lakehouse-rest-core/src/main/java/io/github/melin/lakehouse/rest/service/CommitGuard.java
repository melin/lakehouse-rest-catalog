package io.github.melin.lakehouse.rest.service;

import java.util.function.Function;
import java.util.function.Supplier;

/** 用稳定对象身份校验重试请求。encode 只允许返回不含凭据的短结果。 */
public interface CommitGuard {
    <T> T execute(Object target, Object body, Supplier<String> identity, Supplier<T> action,
                  Function<T, String> encode, Function<String, T> replay);
}
