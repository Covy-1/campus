package com.campus;

import com.campus.shared.SnowflakeIdGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * 组装根（composition root）：唯一知道所有层的地方。
 * 领域层与应用层都不认识 Spring Boot，装配在这里统一完成。
 */
@SpringBootApplication
@EnableTransactionManagement
public class CampusApplication {

    public static void main(String[] args) {
        SpringApplication.run(CampusApplication.class, args);
    }

    /**
     * 同一环境部署多个实例时，各自配置唯一的 workerId。
     */
    @Bean
    public SnowflakeIdGenerator snowflakeIdGenerator(@Value("${campus.worker-id:1}") long workerId) {
        return new SnowflakeIdGenerator(workerId);
    }
}
