package com.realillust.support.postgresql

import org.springframework.boot.test.util.TestPropertyValues
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.stereotype.Component
import org.testcontainers.postgresql.PostgreSQLContainer

@Component
class PostgreSQLContainerInitializer : ApplicationContextInitializer<ConfigurableApplicationContext> {

    override fun initialize(context: ConfigurableApplicationContext) {
        val properties = mapOf<String, String>(
            "spring.datasource.url" to POSTGRESQL_CONTAINER.jdbcUrl,
            "spring.datasource.username" to POSTGRESQL_CONTAINER.username,
            "spring.datasource.password" to POSTGRESQL_CONTAINER.password,
        )
        TestPropertyValues.of(properties).applyTo(context)
    }

    companion object {
        private val POSTGRESQL_CONTAINER = PostgreSQLContainer("postgres:18.4")

        init {
            POSTGRESQL_CONTAINER.start()
        }
    }
}
