package com.campus.it;

import com.campus.bench.BenchRunRecorder;

import java.util.ArrayList;
import java.util.List;

/**
 * 集成测试的轮次登记助手。
 *
 * 每个测试类拥有独立的运行编号，生成的任务记录到 bench_run_item。
 * 测试数据由 cleanup.sh 按轮次清理。
 */
final class BenchRun implements AutoCloseable {

    private final BenchRunRecorder recorder;
    private final String runId;
    private final List<Long> errandIds = new ArrayList<>();

    private BenchRun(BenchRunRecorder recorder, String runId) {
        this.recorder = recorder;
        this.runId = runId;
    }

    static BenchRun start(String scenario) {
        BenchRunRecorder recorder = new BenchRunRecorder(System.getProperty("spring.datasource.url",
                "jdbc:mysql://127.0.0.1:3307/campus_test?useSSL=false&serverTimezone=Asia/Shanghai"),
                System.getProperty("spring.datasource.username", BenchRunRecorder.DEFAULT_USER),
                com.campus.shared.EnvironmentSecrets.required("SPRING_DATASOURCE_PASSWORD"));
        String runId = recorder.startRun("IT", scenario, null, "mvn test 集成测试，应用与中间件同机");
        return new BenchRun(recorder, runId);
    }

    String runId() {
        return runId;
    }

    void track(long errandId) {
        errandIds.add(errandId);
    }

    void finish(String status, String summaryJson) {
        recorder.trackErrands(runId, errandIds);
        recorder.finishRun(runId, status, summaryJson);
    }

    @Override
    public void close() {
        recorder.close();
    }
}
