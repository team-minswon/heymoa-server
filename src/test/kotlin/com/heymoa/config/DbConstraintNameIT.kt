package com.heymoa.config

import com.heymoa.common.infra.persistence.DbConstraint
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import javax.sql.DataSource

/**
 * 코드가 이름으로 알아보는 제약이 **적용된 스키마에 실재하는지** 본다.
 *
 * 코드와 DB 라는 두 출처를 비교한다. 마이그레이션에서 인덱스를 다시 만들며 이름을 바꾸면
 * 여기서 깨진다. 안 깨지면 사용자가 409 대신 500 을 받는 것으로 알게 된다.
 */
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
