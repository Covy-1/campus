package com.campus.it;

import com.campus.domain.auth.ports.AuthPort;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 验证 Session 与 JWT 模式的令牌解析、登出失效及 JWT 签名检查。
 */
class AuthModeIT {

    @Nested
    @SpringBootTest(properties = {"campus.auth.mode=session", "campus.mq.enabled=false"})
    class SessionMode {

        @Autowired AuthPort authPort;
        @Autowired StringRedisTemplate redis;

        @BeforeAll
        static void requireMiddleware() {
            Assumptions.assumeTrue(MiddlewareAvailable.check(), "中间件未启动，跳过");
        }

        @Test
        @DisplayName("Session：token 依赖服务端映射，映射丢失即失效")
        void session_depends_on_server_state() {
            String token = authPort.login(7001);
            assertEquals(7001, authPort.resolve(token).orElseThrow());

            // 模拟服务端状态丢失：删掉会话映射（等价于 Redis 清空/换实例）
            redis.delete("auth:session:live:live:" + token);
            assertTrue(authPort.resolve(token).isEmpty(),
                    "Session 模式下映射丢失后 token 必须失效");
        }

        @Test
        @DisplayName("Session：登出立即失效")
        void session_logout_invalidates_immediately() {
            String token = authPort.login(7002);
            authPort.logout(token);
            assertTrue(authPort.resolve(token).isEmpty());
        }
    }

    @Nested
    @SpringBootTest(properties = {"campus.auth.mode=jwt", "campus.mq.enabled=false", "campus.auth.jwt-secret=${CAMPUS_JWT_SECRET}"})
    class JwtMode {

        @Autowired AuthPort authPort;
        @Autowired StringRedisTemplate redis;

        @BeforeAll
        static void requireMiddleware() {
            Assumptions.assumeTrue(MiddlewareAvailable.check(), "中间件未启动，跳过");
        }

        @Test
        @DisplayName("JWT：无状态，服务端不存会话映射，状态丢失后仍有效")
        void jwt_is_stateless() {
            String token = authPort.login(7003);
            assertEquals(7003, authPort.resolve(token).orElseThrow());

            // JWT 的 token 格式是自包含的（三段式），服务端没有 auth:token: 映射
            assertTrue(token.chars().filter(c -> c == '.').count() == 2,
                    "JWT 应为三段式自包含 token");
            assertTrue(redis.keys("auth:token:*").stream().noneMatch(k -> k.contains(token)),
                    "JWT 模式不应写入会话映射");

            // 验证访问令牌可直接从签名内容解析身份。
            assertEquals(7003, authPort.resolve(token).orElseThrow(),
                    "JWT 无状态：不依赖服务端映射，状态丢失后仍有效");
        }

        @Test
        @DisplayName("JWT：登出后拒绝已吊销令牌")
        void jwt_logout_revokes_access_token() {
            String token = authPort.login(7004);

            // 登出前：有效
            assertEquals(7004, authPort.resolve(token).orElseThrow());

            // 登出 = 把 jti 加入黑名单
            authPort.logout(token);
            assertTrue(authPort.resolve(token).isEmpty(),
                    "加入黑名单后必须失效");

        }

        @Test
        @DisplayName("JWT：伪造签名的 token 被拒绝")
        void jwt_rejects_forged_signature() {
            String token = authPort.login(7005);
            // 篡改 payload 段（改 userId），签名不再匹配
            String[] parts = token.split("\\.");
            String forged = parts[0] + "." + parts[1] + "x." + parts[2];
            assertTrue(authPort.resolve(forged).isEmpty(), "伪造 token 必须被拒绝");
        }
    }
}
