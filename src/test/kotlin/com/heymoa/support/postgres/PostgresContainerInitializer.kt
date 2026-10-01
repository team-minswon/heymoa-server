package com.heymoa.support.postgres

import org.springframework.boot.test.util.TestPropertyValues
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import com.heymoa.support.TestContainers.POSTGRES as POSTGRES_CONTAINER

class PostgresContainerInitializer : ApplicationContextInitializer<ConfigurableApplicationContext> {
    override fun initialize(context: ConfigurableApplicationContext) {
        val properties = mapOf<String, String>(
            "spring.datasource.url" to POSTGRES_CONTAINER.jdbcUrl,
            "spring.datasource.username" to POSTGRES_CONTAINER.username,
            "spring.datasource.password" to POSTGRES_CONTAINER.password,
        )
        TestPropertyValues.of(properties).applyTo(context)
    }
}
