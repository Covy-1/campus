package com.campus.presentation.auth;

import com.campus.domain.auth.ports.AuthPort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Optional;

/** 解析 Bearer 令牌并建立请求身份。直接读取请求头身份只用于显式启用的负载测试环境。 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private final AuthPort authPort;
    private final boolean allowHeaderIdentity;

    public AuthInterceptor(AuthPort authPort,
                           @Value("${campus.auth.allow-header-identity:false}") boolean allowHeaderIdentity) {
        this.authPort = authPort;
        this.allowHeaderIdentity = allowHeaderIdentity;
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse resp, Object handler) {
        Long userId = null;

        // 后门：测试与压测直传 X-User-Id
        if (allowHeaderIdentity) {
            String header = req.getHeader("X-User-Id");
            if (header != null && !header.isBlank()) {
                try {
                    userId = Long.parseLong(header);
                } catch (NumberFormatException ignored) {
                    // 无效头忽略，继续走 token 路径
                }
            }
        }

        // 正门：Bearer token
        if (userId == null) {
            String auth = req.getHeader("Authorization");
            if (auth != null && auth.startsWith("Bearer ")) {
                try {
                    Optional<Long> resolved = authPort.resolve(auth.substring(7).trim());
                    userId = resolved.orElse(null);
                } catch (DataAccessResourceFailureException | QueryTimeoutException unavailable) {
                    // 只转换连接/查询超时：无法确认身份就阻断，编程错误仍交给通用异常处理。
                    throw new AuthDependencyUnavailableException(unavailable);
                }
            }
        }

        if (userId == null || userId <= 0) {
            resp.setStatus(401);
            return false;
        }
        req.setAttribute(CurrentUser.ATTR, userId);
        return true;
    }
}
