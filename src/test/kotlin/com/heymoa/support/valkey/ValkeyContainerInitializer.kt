package com.heymoa.support.valkey

import org.springframework.boot.test.util.TestPropertyValues
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.stereotype.Component
import org.testcontainers.containers.GenericContainer

/**
 * 프로덕션이 ElastiCache **Valkey 9.1** 이라 판을 맞춘다. 목으로는 이 이슈의 핵심인
 * **자가 수신**(발행한 인스턴스가 자기 것을 구독으로 되받는다)을 존재조차 확인할 수 없다.
 */
@Component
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
