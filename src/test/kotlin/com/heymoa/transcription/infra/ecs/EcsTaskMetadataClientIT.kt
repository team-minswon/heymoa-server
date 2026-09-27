package com.heymoa.transcription.infra.ecs

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.services.ecs.EcsClient
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

class EcsTaskMetadataClientIT {
    private val metadata = MockWebServer().apply { start() }
    private val ecs = MockWebServer().apply { start() }
    private val ecsBodies = CopyOnWriteArrayList<String>()

    @AfterEach
    fun shutdown() {
        metadata.shutdown()
        ecs.shutdown()
    }

    /** 운영에서 메타데이터의 DesiredStatus 는 SIGTERM 무렵에야 STOPPED 가 됐다. 그래서 여기는 늘 RUNNING 이다 */
    private fun metadataSays(desired: String = "RUNNING") {
        metadata.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setBody(
                """{"Cluster":"$CLUSTER","TaskARN":"$TASK","DesiredStatus":"$desired","KnownStatus":"RUNNING"}""",
            )
        }
    }

    private fun controlPlaneSays(vararg desired: String) {
        val answers = ArrayDeque(desired.toList())
        ecs.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                ecsBodies += request.body.readUtf8()
                val status = answers.removeFirstOrNull() ?: return MockResponse().setResponseCode(500)
                return MockResponse()
                    .setHeader("Content-Type", "application/x-amz-json-1.1")
                    .setBody(
                        """{"tasks":[{"taskArn":"$TASK","desiredStatus":"$status","lastStatus":"RUNNING"}],"failures":[]}""",
                    )
            }
        }
    }

    private fun client() = EcsTaskMetadataClient(JsonMapper.builder().build(), metadata.url("/v4/abc").toString()) {
        EcsClient.builder()
            .region(it)
            .endpointOverride(URI.create(ecs.url("/").toString()))
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("a", "b")))
            .build()
    }

    @Test
    fun `제어면이 멈추기로 한 태스크만 멈추는 중이다 — 메타데이터가 아직 RUNNING 이어도`() {
        metadataSays("RUNNING")
        controlPlaneSays("RUNNING", "STOPPED")
        val client = client()

        assertThat(client.isStopping()).isFalse()
        assertThat(client.isStopping()).isTrue()
        assertThat(ecsBodies).allSatisfy {
            assertThat(it).contains(CLUSTER).contains(TASK)
        }
    }

    @Test
    fun `자기 태스크는 한 번만 묻는다`() {
        metadataSays()
        controlPlaneSays("RUNNING", "RUNNING", "RUNNING")
        val client = client()

        repeat(3) { client.isStopping() }

        assertThat(metadata.requestCount).isEqualTo(1)
        assertThat(client.taskId).isEqualTo("e55f5dc0f99a4bb987e2f25125ffe18c")
    }

    @Test
    fun `제어면을 못 물으면 던진다 — 드레인 여부를 추측하지 않는다`() {
        metadataSays()
        controlPlaneSays()

        assertThatThrownBy { client().isStopping() }
    }

    @Test
    fun `ECS 밖에서는 묻지 않는다`() {
        val client = EcsTaskMetadataClient(JsonMapper.builder().build(), "")

        assertThat(client.isStopping()).isFalse()
        assertThat(metadata.requestCount).isZero()
        assertThat(ecs.requestCount).isZero()
    }

    private companion object {
        const val CLUSTER = "arn:aws:ecs:ap-northeast-2:110080810555:cluster/heymoa"
        const val TASK = "arn:aws:ecs:ap-northeast-2:110080810555:task/heymoa/e55f5dc0f99a4bb987e2f25125ffe18c"
    }
}
