package com.heymoa.support.valkey

import org.springframework.boot.test.util.TestPropertyValues
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.testcontainers.containers.GenericContainer

class ValkeyContainerInitializer : ApplicationContextInitializer<ConfigurableApplicationContext> {
    override fun initialize(context: ConfigurableApplicationContext) {
        val properties = mapOf(
            "spring.data.redis.host" to VALKEY_CONTAINER.host,
            "spring.data.redis.port" to VALKEY_CONTAINER.getMappedPort(REDIS_PORT).toString(),
        )
        TestPropertyValues.of(properties).applyTo(context)
    }

    companion object {
        private const val REDIS_PORT = 6379
        private val VALKEY_CONTAINER = GenericContainer("valkey/valkey:9.1").withExposedPorts(REDIS_PORT)

        init {
            VALKEY_CONTAINER.start()
        }
    }
}
