package com.heymoa.common.infra.flyway

import org.slf4j.LoggerFactory
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class FlywayRepairConfig {
    private val log = LoggerFactory.getLogger(javaClass)

    @Bean
    fun repairThenMigrate(): FlywayMigrationStrategy = FlywayMigrationStrategy { flyway ->
        val result = flyway.repair()
        log.info(
            "Flyway 기록 정리 완료: alignedCount={}, removedCount={}",
            result.migrationsAligned.size,
            result.migrationsRemoved.size,
        )
        flyway.migrate()
    }
}
