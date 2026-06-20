package com.realillust.support.postgresql

import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component

@Component
class PostgreSQLDataCleaner(
    private val jdbcTemplate: JdbcTemplate,
) {

    fun clear() {
        val tableNames = getTableNames()
            .filterNot { tableName ->
                tableName == "flyway_schema_history" ||
                    tableName.uppercase().startsWith("BATCH_")
            }

        if (tableNames.isEmpty()) {
            return
        }

        jdbcTemplate.execute(ConnectionCallback<Unit> { connection ->
            connection.createStatement().use { statement ->
                val tables = tableNames.joinToString(", ") { tableName -> quote(tableName) }
                statement.execute("TRUNCATE TABLE $tables RESTART IDENTITY CASCADE")
            }
        })
    }

    private fun getTableNames(): List<String> {
        return jdbcTemplate.queryForList(
            """
            SELECT table_name
            FROM information_schema.tables
            WHERE table_schema = current_schema()
              AND table_type = 'BASE TABLE'
            """.trimIndent(),
            String::class.java,
        ).filterNotNull()
    }

    private fun quote(identifier: String): String {
        return "\"" + identifier.replace("\"", "\"\"") + "\""
    }
}
