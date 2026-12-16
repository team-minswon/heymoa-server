package com.heymoa.config

import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText

class ConcurrentIndexMigrationIT(private val flyway: Flyway) : AbstractIntegrationTest() {
    @Test
    @Timeout(30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `운영 설정으로 CONCURRENTLY 인덱스를 만든다`(@TempDir dir: Path) {
        dir.resolve("V1__table.sql").writeText("CREATE TABLE sample (value int);")
        dir.resolve("V2__index.sql").writeText("CREATE INDEX CONCURRENTLY idx_sample ON sample (value);")
        val sample = Flyway.configure()
            .configuration(flyway.configuration)
            .locations("filesystem:$dir")
            .schemas(SCHEMA)
            .cleanDisabled(false)
            .load()

        try {
            assertThat(sample.migrate().migrationsExecuted).isEqualTo(2)
        } finally {
            sample.clean()
        }
    }

    private companion object {
        const val SCHEMA = "concurrent_index_sample"
    }
}
