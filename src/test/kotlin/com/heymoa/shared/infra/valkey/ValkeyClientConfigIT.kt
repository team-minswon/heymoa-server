package com.heymoa.shared.infra.valkey

import com.heymoa.support.AbstractIntegrationTest
import io.lettuce.core.protocol.Command
import io.lettuce.core.protocol.CommandType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import java.time.Duration

class ValkeyClientConfigIT(private val factory: LettuceConnectionFactory) : AbstractIntegrationTest() {
    @Test
    fun `연결 초기화 시한은 길게 두고 명령 시한은 2초로 고정한다`() {
        val configuration = factory.clientConfiguration
        val source = configuration.clientOptions.orElseThrow().timeoutOptions.source
        val commandTimeout = Duration.of(
            source.getTimeout(Command<String, String, String>(CommandType.PUBLISH, null)),
            source.timeUnit.toChronoUnit(),
        )

        assertThat(configuration.commandTimeout).isEqualTo(Duration.ofSeconds(10))
        assertThat(commandTimeout).isEqualTo(Duration.ofSeconds(2))
    }
}
