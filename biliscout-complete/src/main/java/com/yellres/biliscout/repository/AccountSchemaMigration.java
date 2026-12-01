package com.yellres.biliscout.repository;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

@Component
@DependsOnDatabaseInitialization
class AccountSchemaMigration {
    private static final String USERNAME_INDEX = "scout_account_display_name_uq";
    private final JdbcTemplate jdbc;

    AccountSchemaMigration(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    void migrate() {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            Set<String> requiredLegacyColumns = new HashSet<>();
            String table;
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT * FROM scout_account WHERE 1 = 0")) {
                var columns = rows.getMetaData();
                table = columns.getTableName(1);
                for (int i = 1; i <= columns.getColumnCount(); i++) {
                    String name = columns.getColumnName(i).toLowerCase(Locale.ROOT);
                    if (("email".equals(name) || "browser_hash".equals(name))
                            && columns.isNullable(i) == ResultSetMetaData.columnNoNulls) {
                        requiredLegacyColumns.add(name);
                    }
                }
            }
            if (requiredLegacyColumns.isEmpty()) return null;

            // Install uniqueness before making the legacy columns optional.
            boolean hasUsernameIndex = false;
            var metadata = connection.getMetaData();
            try (var indexes = metadata.getIndexInfo(connection.getCatalog(), connection.getSchema(), table, true, false)) {
                while (indexes.next()) {
                    if (USERNAME_INDEX.equalsIgnoreCase(indexes.getString("INDEX_NAME"))) {
                        hasUsernameIndex = true;
                        break;
                    }
                }
            }
            boolean mysql = "MySQL".equals(metadata.getDatabaseProductName());
            try (var statement = connection.createStatement()) {
                if (!hasUsernameIndex) {
                    statement.execute("ALTER TABLE scout_account ADD CONSTRAINT "
                            + USERNAME_INDEX + " UNIQUE (display_name)");
                }
                if (requiredLegacyColumns.contains("email")) {
                    statement.execute(mysql
                            ? "ALTER TABLE scout_account MODIFY COLUMN email VARCHAR(254) NULL"
                            : "ALTER TABLE scout_account ALTER COLUMN email DROP NOT NULL");
                }
                if (requiredLegacyColumns.contains("browser_hash")) {
                    statement.execute(mysql
                            ? "ALTER TABLE scout_account MODIFY COLUMN browser_hash CHAR(64) NULL"
                            : "ALTER TABLE scout_account ALTER COLUMN browser_hash DROP NOT NULL");
                }
            }
            return null;
        });

        jdbc.execute((ConnectionCallback<Void>) connection -> {
            addColumn(connection, "scout_account", "password_hash", "VARCHAR(150)");
            addColumn(connection, "scout_session", "credential_verified", "BOOLEAN NOT NULL DEFAULT FALSE");
            return null;
        });
    }

    private static void addColumn(Connection connection, String table, String name, String type) throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT * FROM " + table + " WHERE 1 = 0")) {
            var columns = rows.getMetaData();
            for (int index = 1; index <= columns.getColumnCount(); index++) {
                if (name.equalsIgnoreCase(columns.getColumnName(index))) return;
            }
        }
        try (var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE " + table + " ADD COLUMN " + name + " " + type);
        } catch (SQLException error) {
            // Another startup may have added the same column after the metadata check.
            if (error.getErrorCode() != 1060 && !"42S21".equals(error.getSQLState())) throw error;
        }
    }
}
