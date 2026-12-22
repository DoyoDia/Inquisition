package moe.dazecake.inquisition.config;

import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;

@Slf4j
@Configuration
public class DatabaseInitConfig {

    @Value("${inquisition.schema.auto-init:true}")
    private boolean autoInitSchema;

    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource.hikari")
    public HikariDataSource dataSource(DataSourceProperties properties) {
        String url = properties.getUrl();
        String username = properties.getUsername();
        String password = properties.getPassword();
        String driverClassName = properties.getDriverClassName();

        ensureMysqlDatabaseExists(url, username, password, driverClassName);

        HikariDataSource dataSource = properties.initializeDataSourceBuilder()
                .type(HikariDataSource.class)
                .build();

        if (autoInitSchema) {
            ensureTablesAndIndexes(dataSource, url);
        }
        return dataSource;
    }

    private void ensureMysqlDatabaseExists(String url, String username, String password, String driverClassName) {
        if (url == null || !url.startsWith("jdbc:mysql://")) {
            return;
        }
        try {
            if (driverClassName != null && !driverClassName.isBlank()) {
                Class.forName(driverClassName);
            }
            int qIndex = url.indexOf('?');
            String baseUrl = qIndex >= 0 ? url.substring(0, qIndex) : url;
            int slashIndex = baseUrl.lastIndexOf('/');
            if (slashIndex <= "jdbc:mysql://".length()) {
                return;
            }
            String serverUrl = baseUrl.substring(0, slashIndex);
            String queryPart = qIndex >= 0 ? url.substring(qIndex) : "";
            String dbName = baseUrl.substring(slashIndex + 1);
            if (!dbName.matches("^[a-zA-Z0-9_\\-]+$")) {
                log.warn("【审判庭初始化】 跳过非常规数据库名自动建库: {}", dbName);
                return;
            }
            try (Connection connection = DriverManager.getConnection(serverUrl + queryPart, username, password);
                 Statement statement = connection.createStatement()) {
                statement.executeUpdate(
                        "CREATE DATABASE IF NOT EXISTS `" + dbName + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"
                );
                log.info("【审判庭初始化】 数据库检查/创建成功: {}", dbName);
            }
        } catch (Exception e) {
            log.warn("【审判庭初始化】 自动建库失败(若数据库已存在可忽略): {}", e.getMessage());
        }
    }

    private void ensureTablesAndIndexes(DataSource dataSource, String url) {
        boolean isMysql = url != null && url.startsWith("jdbc:mysql://");
        String jsonType = isMysql ? "JSON" : "CLOB";
        String textType = isMysql ? "TEXT" : "CLOB";
        String tableSuffix = isMysql ? " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci" : "";

        List<String> tableDdls = List.of(
                """
                CREATE TABLE IF NOT EXISTS `account` (
                    `id` BIGINT NOT NULL AUTO_INCREMENT,
                    `name` VARCHAR(255) DEFAULT NULL,
                    `account` VARCHAR(255) DEFAULT NULL,
                    `password` VARCHAR(255) DEFAULT NULL,
                    `freeze` INT DEFAULT 0,
                    `server` BIGINT DEFAULT 0,
                    `task_type` VARCHAR(64) DEFAULT 'daily',
                    `config` %s DEFAULT NULL,
                    `active` %s DEFAULT NULL,
                    `notice` %s DEFAULT NULL,
                    `b_limit_device` %s DEFAULT NULL,
                    `refresh` INT DEFAULT 1,
                    `agent` BIGINT DEFAULT NULL,
                    `create_time` DATETIME DEFAULT NULL,
                    `update_time` DATETIME DEFAULT NULL,
                    `expire_time` DATETIME DEFAULT NULL,
                    `delete` INT DEFAULT 0,
                    PRIMARY KEY (`id`)
                )%s
                """.formatted(jsonType, jsonType, jsonType, jsonType, tableSuffix),
                """
                CREATE TABLE IF NOT EXISTS `admin` (
                    `id` BIGINT NOT NULL AUTO_INCREMENT,
                    `username` VARCHAR(255) DEFAULT NULL,
                    `password` VARCHAR(255) DEFAULT NULL,
                    `permission` VARCHAR(64) DEFAULT NULL,
                    `notice` %s DEFAULT NULL,
                    `delete` INT DEFAULT 0,
                    PRIMARY KEY (`id`)
                )%s
                """.formatted(textType, tableSuffix),
                """
                CREATE TABLE IF NOT EXISTS `device` (
                    `id` BIGINT NOT NULL AUTO_INCREMENT,
                    `device_name` VARCHAR(255) DEFAULT NULL,
                    `device_token` VARCHAR(255) DEFAULT NULL,
                    `chinac` INT DEFAULT 0,
                    `region` VARCHAR(255) DEFAULT NULL,
                    `expire_time` DATETIME DEFAULT NULL,
                    `delete` INT DEFAULT 0,
                    PRIMARY KEY (`id`)
                )%s
                """.formatted(tableSuffix),
                """
                CREATE TABLE IF NOT EXISTS `log` (
                    `id` BIGINT NOT NULL AUTO_INCREMENT,
                    `level` VARCHAR(32) DEFAULT NULL,
                    `task_type` VARCHAR(64) DEFAULT NULL,
                    `title` VARCHAR(255) DEFAULT NULL,
                    `detail` %s DEFAULT NULL,
                    `image_url` %s DEFAULT NULL,
                    `from` VARCHAR(255) DEFAULT NULL,
                    `server` BIGINT DEFAULT NULL,
                    `name` VARCHAR(255) DEFAULT NULL,
                    `account` VARCHAR(255) DEFAULT NULL,
                    `password` VARCHAR(255) DEFAULT NULL,
                    `time` DATETIME DEFAULT NULL,
                    `delete` INT DEFAULT 0,
                    PRIMARY KEY (`id`)
                )%s
                """.formatted(textType, textType, tableSuffix),
                """
                CREATE TABLE IF NOT EXISTS `cdk` (
                    `id` BIGINT NOT NULL AUTO_INCREMENT,
                    `cdk` VARCHAR(255) DEFAULT NULL,
                    `type` VARCHAR(64) DEFAULT NULL,
                    `param` INT DEFAULT NULL,
                    `tag` VARCHAR(255) DEFAULT NULL,
                    `is_agent` INT DEFAULT 0,
                    `agent` BIGINT DEFAULT NULL,
                    `used` INT DEFAULT 0,
                    PRIMARY KEY (`id`)
                )%s
                """.formatted(tableSuffix),
                """
                CREATE TABLE IF NOT EXISTS `pro_user` (
                    `id` BIGINT NOT NULL AUTO_INCREMENT,
                    `username` VARCHAR(255) DEFAULT NULL,
                    `password` VARCHAR(255) DEFAULT NULL,
                    `permission` VARCHAR(64) DEFAULT NULL,
                    `balance` DOUBLE DEFAULT 0,
                    `discount` DOUBLE DEFAULT 1,
                    `authorization` VARCHAR(255) DEFAULT NULL,
                    `expire_time` DATETIME DEFAULT NULL,
                    `delete` INT DEFAULT 0,
                    PRIMARY KEY (`id`)
                )%s
                """.formatted(tableSuffix),
                """
                CREATE TABLE IF NOT EXISTS `bill` (
                    `id` BIGINT NOT NULL AUTO_INCREMENT,
                    `order_no` VARCHAR(255) DEFAULT NULL,
                    `platform_order_no` VARCHAR(255) DEFAULT NULL,
                    `pay_type` VARCHAR(64) DEFAULT NULL,
                    `pay_url` %s DEFAULT NULL,
                    `type` VARCHAR(64) DEFAULT NULL,
                    `param` %s DEFAULT NULL,
                    `user_id` BIGINT DEFAULT NULL,
                    `amount` DOUBLE DEFAULT NULL,
                    `actual_pay_amount` DOUBLE DEFAULT NULL,
                    `state` INT DEFAULT 0,
                    `update_time` DATETIME DEFAULT NULL,
                    PRIMARY KEY (`id`)
                )%s
                """.formatted(textType, textType, tableSuffix)
        );

        List<String> indexDdls = List.of(
                "CREATE INDEX idx_account_account ON `account` (`account`)",
                "CREATE INDEX idx_account_agent_expire ON `account` (`agent`, `expire_time`)",
                "CREATE INDEX idx_account_delete_expire ON `account` (`delete`, `expire_time`)",
                "CREATE INDEX idx_device_token ON `device` (`device_token`)",
                "CREATE INDEX idx_log_account_id ON `log` (`account`, `id`)",
                "CREATE INDEX idx_cdk_cdk ON `cdk` (`cdk`)",
                "CREATE INDEX idx_bill_platform_order_no ON `bill` (`platform_order_no`)"
        );

        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            for (String ddl : tableDdls) {
                statement.execute(ddl);
            }
            for (String idx : indexDdls) {
                try {
                    statement.execute(idx);
                } catch (Exception ignored) {
                    // Index already exists on existing production databases
                }
            }
            log.info("【审判庭初始化】 数据表与索引校验完成");
        } catch (Exception e) {
            log.error("【审判庭初始化】 数据表初始化失败", e);
        }
    }
}
