package com.realillust.support.postgres

import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.queryForList
import org.springframework.stereotype.Component

@Component
class PostgresDataCleaner(private val jdbcTemplate: JdbcTemplate) {
    fun clear() {
        val tableNames = getTableNames()
            .filterNot { tableName ->
                tableName == "flyway_schema_history" ||
                    tableName.uppercase().startsWith("BATCH_")
            }

        if (tableNames.isEmpty()) {
            return
        }

        jdbcTemplate.execute(
            ConnectionCallback { connection ->
                connection.createStatement().use { statement ->
                    val tables = tableNames.joinToString(", ") { tableName -> quote(tableName) }
                    statement.execute("TRUNCATE TABLE $tables RESTART IDENTITY CASCADE")
                }
            },
        )
    }

    private fun getTableNames(): List<String> = jdbcTemplate.queryForList<String>(
        """
            SELECT table_name
            FROM information_schema.tables
            WHERE table_schema = current_schema()
              AND table_type = 'BASE TABLE'
        """.trimIndent(),
    ).filterNotNull()

    private fun quote(identifier: String): String = "\"" + identifier.replace("\"", "\"\"") + "\""
}
