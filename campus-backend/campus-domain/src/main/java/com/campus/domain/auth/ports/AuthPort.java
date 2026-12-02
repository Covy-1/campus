package com.campus.domain.auth.ports;

import java.util.Optional;

/** 应用认证端口，统一会话的签发、校验与注销。 */
public interface AuthPort {

    /** 登录：为 userId 签发 token。同一用户可持有多个 token（多端） */
    String login(long userId);

    /** token -> userId。不存在或已过期返回 empty */
    Optional<Long> resolve(String token);

    /** 登出：删除 token */
    void logout(String token);
}
