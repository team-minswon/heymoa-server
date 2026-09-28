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
import software.amazon.awssdk.services.elasticloadbalancingv2.ElasticLoadBalancingV2Client
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.CopyOnWriteArrayList

class EcsTaskMetadataClientIT {
    private val metadata = MockWebServer().apply { start() }
    private val ecs = MockWebServer().apply { start() }
    private val elb = MockWebServer().apply { start() }
    private val ecsBodies = CopyOnWriteArrayList<String>()

    @AfterEach
    fun shutdown() {
        metadata.shutdown()
        ecs.shutdown()
        elb.shutdown()
    }

    /** 운영에서 메타데이터의 DesiredStatus 는 SIGTERM 무렵에야 STOPPED 가 됐다. 그래서 여기는 늘 RUNNING 이다 */
    private fun metadataSays(desired: String = "RUNNING") {
        metadata.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setBody(
                """{"Cluster":"$CLUSTER","TaskARN":"$TASK","DesiredStatus":"$desired","KnownStatus":"RUNNING",
                  "Containers":[{"Name":"heymoa-app","Networks":[{"NetworkMode":"awsvpc","IPv4Addresses":["$MY_IP"]}]}]}""",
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

    /** ALB 가 본 대상들. `(IP, 상태)` */
    private fun loadBalancerSays(vararg targets: Pair<String, String>) {
        val members = targets.joinToString("") { (ip, state) ->
            "<member><Target><Id>$ip</Id><Port>8080</Port></Target><TargetHealth><State>$state</State></TargetHealth></member>"
        }
        elb.enqueue(
            MockResponse().setHeader("Content-Type", "text/xml").setBody(
                """<DescribeTargetHealthResponse xmlns="http://elasticloadbalancing.amazonaws.com/doc/2015-12-01/">""" +
                    "<DescribeTargetHealthResult><TargetHealthDescriptions>$members</TargetHealthDescriptions>" +
                    "</DescribeTargetHealthResult>" +
                    "<ResponseMetadata><RequestId>r</RequestId></ResponseMetadata></DescribeTargetHealthResponse>",
            ),
        )
    }

    private val credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create("a", "b"))

    private fun client(targetGroupArn: String = TARGET_GROUP) = EcsTaskMetadataClient(
        objectMapper = JsonMapper.builder().build(),
        baseUri = metadata.url("/v4/abc").toString(),
        targetGroupArn = targetGroupArn,
        ecsFor = {
            EcsClient.builder().region(it).endpointOverride(URI.create(ecs.url("/").toString()))
                .credentialsProvider(credentials).build()
        },
        elbFor = {
            ElasticLoadBalancingV2Client.builder().region(it).endpointOverride(URI.create(elb.url("/").toString()))
                .credentialsProvider(credentials).build()
        },
    )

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
        val client = EcsTaskMetadataClient(JsonMapper.builder().build(), "", TARGET_GROUP)

        assertThat(client.isStopping()).isFalse()
        assertThat(client.isOutOfLoadBalancer()).isTrue()
        assertThat(metadata.requestCount).isZero()
        assertThat(ecs.requestCount).isZero()
    }

    @Test
    fun `ALB 가 내 IP 를 draining 으로 보면 빠진 것이다 — 내 대상 그룹을 묻는다`() {
        metadataSays()
        loadBalancerSays(OTHER_IP to "healthy", MY_IP to "draining")

        assertThat(client().isOutOfLoadBalancer()).isTrue()
        val request = elb.takeRequest().body.readUtf8()
        assertThat(request)
            .contains("Action=DescribeTargetHealth")
            .contains("TargetGroupArn=" + URLEncoder.encode(TARGET_GROUP, Charsets.UTF_8))
    }

    @Test
    fun `ALB 가 아직 내 IP 로 보내면 빠지지 않은 것이다`() {
        metadataSays()
        loadBalancerSays(MY_IP to "healthy", OTHER_IP to "draining")

        assertThat(client().isOutOfLoadBalancer()).isFalse()
    }

    @Test
    fun `대상 목록에 내 IP 가 없으면 이미 빠진 것이다`() {
        metadataSays()
        loadBalancerSays(OTHER_IP to "healthy")

        assertThat(client().isOutOfLoadBalancer()).isTrue()
    }

    @Test
    fun `ALB 를 못 물으면 던진다 — 부르는 쪽이 지금처럼 옮긴다`() {
        metadataSays()
        elb.enqueue(MockResponse().setResponseCode(403))

        assertThatThrownBy { client().isOutOfLoadBalancer() }
        assertThat(elb.requestCount).isEqualTo(1)
    }

    @Test
    fun `대상 그룹을 모르면(로컬·lab) ALB 를 묻지 않고 빠진 것으로 본다 — 지금 동작 그대로`() {
        metadataSays()

        assertThat(client(targetGroupArn = "").isOutOfLoadBalancer()).isTrue()
        assertThat(elb.requestCount).isZero()
    }

    private companion object {
        const val CLUSTER = "arn:aws:ecs:ap-northeast-2:110080810555:cluster/heymoa"
        const val TASK = "arn:aws:ecs:ap-northeast-2:110080810555:task/heymoa/e55f5dc0f99a4bb987e2f25125ffe18c"
        const val TARGET_GROUP = "arn:aws:elasticloadbalancing:ap-northeast-2:110080810555:targetgroup/app/d72d6e2b"
        const val MY_IP = "10.30.16.229"
        const val OTHER_IP = "10.30.6.202"
    }
}
