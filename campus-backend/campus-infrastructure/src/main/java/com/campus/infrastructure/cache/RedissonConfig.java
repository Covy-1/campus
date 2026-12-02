package com.campus.infrastructure.cache;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 为详情缓存与布隆过滤器提供独立的 Redis 客户端连接池。 */
@Configuration
public class RedissonConfig {

    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(
            @Value("${spring.data.redis.host:127.0.0.1}") String host,
            @Value("${spring.data.redis.port:6380}") int port,
            @Value("${campus.cache.redisson-pool-size:16}") int poolSize,
            @Value("${spring.data.redis.username:}") String username,
            @Value("${spring.data.redis.password:}") String password) {
        return Redisson.create(configuration(host, port, poolSize, username, password));
    }

    Config configuration(String host, int port, int poolSize, String username, String password) {
        Config config = new Config();
        var server = config.useSingleServer()
                .setAddress("redis://" + host + ":" + port)
                .setConnectionPoolSize(poolSize)
                .setConnectionMinimumIdleSize(Math.max(2, poolSize / 4))
                .setTimeout(2000);
        // 与 Spring Data Redis 共享外部注入的认证配置，避免只配置 Lettuce 后 Redisson 连不上。
        if (username != null && !username.isBlank()) server.setUsername(username);
        if (password != null && !password.isBlank()) server.setPassword(password);
        return config;
    }
}
