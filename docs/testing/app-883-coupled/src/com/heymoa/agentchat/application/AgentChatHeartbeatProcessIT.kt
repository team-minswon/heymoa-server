package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.AgentChatTurnMetrics
import com.heymoa.agentchat.infra.AgentChatTurnWatchdogProperties
import com.heymoa.agentchat.infra.redis.AgentChatStreamKeys
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import com.heymoa.agentchat.infra.redis.AgentChatStreamWriter
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 실제 AI heartbeat와 자연 만료, 실제 서버 시각을 사용하는 수동 결합 QA입니다. */
class AgentChatHeartbeatProcessIT(
    private val fixtures: Fixtures,
    private val repository: AgentChatTurnRepository,
    private val redis: StringRedisTemplate,
    private val reader: AgentChatStreamReader,
    private val writer: AgentChatStreamWriter,
    private val settle: SettleAgentChatTurnHandler,
    private val metrics: AgentChatTurnMetrics,
) : AbstractIntegrationTest() {
    @Test
    fun `실제 AI 프로세스 SIGKILL 후 자연 만료로 지원 턴만 실패하고 구 AI 턴은 유지됩니다`() {
        val (_, _, supported) = fixtures.liveTurn()
        val (_, _, legacy) = fixtures.liveTurn()
        val factory = redis.connectionFactory as LettuceConnectionFactory
        val ai = File(requireNotNull(System.getenv("APP883_AI_WT")))
        val python = File(ai, ".venv/bin/python")
        val process = ProcessBuilder(
            python.absolutePath, "-c", WORKER,
            "redis://${factory.hostName}:${factory.port}/0", supported,
        ).directory(ai).apply {
            environment()["PYTHONPATH"] = File(ai, "src").absolutePath
            redirectError(ProcessBuilder.Redirect.INHERIT)
        }.start()
        val output = Executors.newSingleThreadExecutor()
        val wallClock = Clock.systemUTC()
        val watchdog = FailStaleAgentChatTurnsService(
            repository, reader, writer, settle, wallClock, metrics,
            AgentChatTurnWatchdogProperties(heartbeatEnabled = true),
        )
        try {
            val token = output.submit<String?> { process.inputReader().use { it.readLine() } }.get(10, TimeUnit.SECONDS)
            UUID.fromString(requireNotNull(token))
            val acceptedAt = wallClock.instant()
            val observed = requireNotNull(repository.findById(supported))
            assertThat(repository.recordHeartbeatToken(supported, token, observed.updatedAt, acceptedAt)).isTrue()
            val key = AgentChatStreamKeys.heartbeatKey(supported)
            assertThat(redis.opsForValue().get(key)).isEqualTo(token)
            assertThat(redis.getExpire(key)).isBetween(1L, 45L)
            assertThat(watchdog()).isZero()
            process.destroyForcibly()
            assertThat(process.waitFor(5, TimeUnit.SECONDS)).isTrue()
            assertThat(process.isAlive).isFalse()
            val killedAt = Instant.now()
            var expiredAt: Instant? = null
            val deadline = acceptedAt.plusSeconds(75)
            while (Instant.now().isBefore(deadline)) {
                if (expiredAt == null && redis.opsForValue().get(key) == null) expiredAt = Instant.now()
                watchdog()
                if (repository.findById(supported)?.status == AgentChatTurnStatus.FAILED) break
                Thread.sleep(250)
            }
            val finishedAt = Instant.now()
            val failed = requireNotNull(repository.findById(supported))
            assertThat(expiredAt).isNotNull()
            assertThat(failed.status).isEqualTo(AgentChatTurnStatus.FAILED)
            assertThat(failed.failureCode).isEqualTo(TurnFailureCode.TURN_TIMEOUT)
            assertThat(requireNotNull(repository.findById(legacy)).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
            assertThat(Duration.between(acceptedAt, finishedAt).seconds).isBetween(60L, 75L)
            println(
                "APP883_COUPLED accepted=$acceptedAt killed=$killedAt expired=$expiredAt settled=$finishedAt " +
                    "elapsedMs=${Duration.between(acceptedAt, finishedAt).toMillis()} " +
                    "supported=FAILED/TURN_TIMEOUT legacy=IN_PROGRESS realWallClock=true naturalExpiry=true",
            )
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
            output.shutdownNow()
        }
    }

    companion object {
        private val WORKER = """
            import asyncio, sys
            import redis.asyncio as valkey
            from heymoa.application.policies.runtime import TurnHeartbeatPolicy
            from heymoa.infrastructure.persistence.turn_heartbeat import ValkeyTurnHeartbeat

            async def main():
                client = valkey.from_url(sys.argv[1], decode_responses=True)
                heartbeat = ValkeyTurnHeartbeat(client, TurnHeartbeatPolicy())
                token = await heartbeat.open_execution(sys.argv[2])
                async with heartbeat.hold_execution(sys.argv[2], token):
                    print(token, flush=True)
                    await asyncio.Event().wait()

            asyncio.run(main())
        """.trimIndent()
    }
}
