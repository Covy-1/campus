package com.campus.worker;

import com.campus.shared.SnowflakeIdGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WorkerBeans {

    /**
     * worker 用独立的 workerId（默认 2），避免与在线服务（默认 1）生成重复 ID。
     * 在同一环境并行运行多个进程时分别配置各自的 workerId。
     */
    @Bean
    public SnowflakeIdGenerator snowflakeIdGenerator(@Value("${campus.worker-id:2}") long workerId) {
        return new SnowflakeIdGenerator(workerId);
    }
}
