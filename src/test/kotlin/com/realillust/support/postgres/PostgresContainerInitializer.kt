package com.realillust.support.postgres

import org.springframework.boot.test.util.TestPropertyValues
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.stereotype.Component
import org.testcontainers.postgresql.PostgreSQLContainer

@Component
class PostgresContainerInitializer : ApplicationContextInitializer<ConfigurableApplicationContext> {
    override fun initialize(context: ConfigurableApplicationContext) {
        val properties = mapOf<String, String>(
            "spring.datasource.url" to POSTGRES_CONTAINER.jdbcUrl,
            "spring.datasource.username" to POSTGRES_CONTAINER.username,
            "spring.datasource.password" to POSTGRES_CONTAINER.password,
            "auth.access-token.secret" to "test-access-token-secret-12345678901234567890",
            "auth.refresh-token.hash-secret" to "test-refresh-token-secret-12345678901234567890",
        )
        TestPropertyValues.of(properties).applyTo(context)
    }

    companion object {
        private val POSTGRES_CONTAINER = PostgreSQLContainer("postgres:18.4")

        init {
            POSTGRES_CONTAINER.start()
        }
    }
}
