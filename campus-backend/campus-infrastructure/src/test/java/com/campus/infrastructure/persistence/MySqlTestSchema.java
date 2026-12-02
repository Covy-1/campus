package com.campus.infrastructure.persistence;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;

import static java.nio.charset.StandardCharsets.UTF_8;

final class MySqlTestSchema {
    private static final Path SCHEMA = Path.of("docker/migrations/B004__campus_schema.sql");

    private MySqlTestSchema() {
    }

    static void initialize(DataSource dataSource) throws SQLException {
        execute(dataSource, SCHEMA);
    }

    static void seedDemoAccounts(DataSource dataSource) throws SQLException {
        execute(dataSource, Path.of("docker/seeds/demo.sql"));
    }

    private static void execute(DataSource dataSource, Path script) throws SQLException {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.isRegularFile(root.resolve(SCHEMA))) {
            root = root.getParent();
        }
        if (root == null) {
            throw new IllegalStateException("Campus database schema not found: " + SCHEMA);
        }
        var resource = new EncodedResource(new FileSystemResource(root.resolve(script)), UTF_8);
        try (var connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, resource);
        }
    }
}
