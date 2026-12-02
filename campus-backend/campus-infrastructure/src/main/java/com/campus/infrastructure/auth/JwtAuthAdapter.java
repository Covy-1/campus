package com.campus.infrastructure.auth;

import com.campus.domain.auth.ports.RefreshTokenPort;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

/** JWT 认证适配器。签名密钥由环境注入，Redis 保存吊销状态和刷新令牌。 */
@Component
@ConditionalOnProperty(name = "campus.auth.mode", havingValue = "jwt")
public class JwtAuthAdapter implements RefreshTokenPort {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthAdapter.class);
    private final String revokedPrefix;
    private final String refreshPrefix;
    private final String issuer;

    private final SecretKey key;
    private final StringRedisTemplate redis;
    private final long ttlMinutes;
    private final long refreshTtlMinutes;

    public JwtAuthAdapter(StringRedisTemplate redis,
                          @Value("${campus.auth.jwt-secret}") String secret,
                          @Value("${campus.auth.session-ttl-minutes:120}") long ttlMinutes,
                          @Value("${campus.auth.refresh-ttl-minutes:10080}") long refreshTtlMinutes,
                          @Value("${campus.auth.demo-login-enabled:false}") boolean demo,
                          @Value("${campus.auth.issuer:campus}") String issuer) {
        this.redis = redis;
        this.issuer = issuer + (demo ? ":demo" : ":live");
        this.revokedPrefix = "auth:jwt:" + this.issuer + ":revoked:";
        this.refreshPrefix = "auth:jwt:" + this.issuer + ":refresh:";
        this.ttlMinutes = ttlMinutes;
        this.refreshTtlMinutes = refreshTtlMinutes;
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String login(long userId) {
        return issueAccessToken(userId);
    }

    @Override
    public TokenPair loginWithRefresh(long userId) {
        return new TokenPair(issueAccessToken(userId), issueRefreshToken(userId));
    }

    @Override
    public Optional<TokenPair> refresh(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return Optional.empty();
        }
        String key = refreshPrefix + refreshToken;
        String userIdText = redis.opsForValue().getAndDelete(key);
        if (userIdText == null) {
            return Optional.empty();
        }
        long userId = Long.parseLong(userIdText);
        return Optional.of(new TokenPair(issueAccessToken(userId), issueRefreshToken(userId)));
    }

    @Override
    public void revokeRefresh(String refreshToken) {
        if (refreshToken != null && !refreshToken.isBlank()) {
            redis.delete(refreshPrefix + refreshToken);
        }
    }

    private String issueAccessToken(long userId) {
        Date now = new Date();
        return Jwts.builder()
                .issuer(issuer)
                .subject(String.valueOf(userId))
                .id(UUID.randomUUID().toString())          // jti：吊销黑名单的键
                .issuedAt(now)
                .expiration(new Date(now.getTime() + ttlMinutes * 60_000))
                .signWith(key)
                .compact();
    }

    private String issueRefreshToken(long userId) {
        String token = UUID.randomUUID().toString().replace("-", "");
        redis.opsForValue().set(refreshPrefix + token, String.valueOf(userId),
                Duration.ofMinutes(refreshTtlMinutes));
        return token;
    }

    @Override
    public Optional<Long> resolve(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            Jws<Claims> jws = Jwts.parser().verifyWith(key).requireIssuer(issuer).build().parseSignedClaims(token);
            Claims claims = jws.getPayload();
            // 黑名单检查：被吊销的 jti 即使签名与有效期都合法也拒绝
            String jti = claims.getId();
            if (jti != null && Boolean.TRUE.equals(AuthRedisRead.execute(() -> redis.hasKey(revokedPrefix + jti)))) {
                return Optional.empty();
            }
            return Optional.of(Long.parseLong(claims.getSubject()));
        } catch (JwtException | IllegalArgumentException e) {
            // 签名伪造 / 过期 / 格式错误：一律视为无效
            return Optional.empty();
        }
    }

    @Override
    public void logout(String token) {
        try {
            Jws<Claims> jws = Jwts.parser().verifyWith(key).requireIssuer(issuer).build().parseSignedClaims(token);
            Claims claims = jws.getPayload();
            String jti = claims.getId();
            long remainMs = claims.getExpiration().getTime() - System.currentTimeMillis();
            if (jti != null && remainMs > 0) {
                // 黑名单 TTL = token 剩余有效期：token 自然过期后黑名单自动清理
                redis.opsForValue().set(revokedPrefix + jti, "1", Duration.ofMillis(remainMs));
            }
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("登出的 token 已无效，忽略");
        }
    }
}
