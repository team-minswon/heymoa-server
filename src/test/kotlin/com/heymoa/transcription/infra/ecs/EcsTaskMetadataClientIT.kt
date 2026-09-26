package com.heymoa.transcription.infra.ecs

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class EcsTaskMetadataClientIT {
    private val server = MockWebServer().apply { start() }

    @AfterEach
    fun shutdown() = server.shutdown()

    @Test
    fun `멈추라는 지시를 받은 태스크만 멈추는 중이다`() {
        server.enqueue(MockResponse().setBody("""{"DesiredStatus":"RUNNING","KnownStatus":"RUNNING"}"""))
        server.enqueue(MockResponse().setBody("""{"DesiredStatus":"STOPPED","KnownStatus":"RUNNING"}"""))
        val client = EcsTaskMetadataClient(JsonMapper.builder().build(), server.url("/v4/abc").toString())

        assertThat(client.isStopping()).isFalse()
        assertThat(client.isStopping()).isTrue()
        assertThat(server.takeRequest().path).isEqualTo("/v4/abc/task")
    }

    @Test
    fun `ECS 밖에서는 묻지 않는다`() {
        assertThat(EcsTaskMetadataClient(JsonMapper.builder().build(), "").isStopping()).isFalse()
        assertThat(server.requestCount).isZero()
    }
}
