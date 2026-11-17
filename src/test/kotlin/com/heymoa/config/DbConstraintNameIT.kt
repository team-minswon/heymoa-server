package com.heymoa.config

import com.heymoa.shared.application.DbConstraint
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import javax.sql.DataSource

class DbConstraintNameIT(private val dataSource: DataSource) : AbstractIntegrationTest() {
    @Test
    fun `코드가 아는 제약 이름은 전부 스키마에 있다`() {
        val applied = dataSource.connection.use { connection ->
            connection.prepareStatement(
                "select conname from pg_constraint union select indexname from pg_indexes where schemaname = 'public'",
            ).use { statement ->
                statement.executeQuery().use { rows ->
                    generateSequence { if (rows.next()) rows.getString(1) else null }.toSet()
                }
            }
        }

        assertThat(DbConstraint.entries.map { it.constraintName }).isSubsetOf(applied)
    }
}
