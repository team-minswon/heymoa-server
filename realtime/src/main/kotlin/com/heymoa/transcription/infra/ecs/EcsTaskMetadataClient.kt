package com.heymoa.transcription.infra.ecs

import com.heymoa.transcription.application.TaskMetadataPort
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.ecs.EcsClient
import software.amazon.awssdk.services.elasticloadbalancingv2.ElasticLoadBalancingV2Client
import software.amazon.awssdk.services.elasticloadbalancingv2.model.TargetHealthStateEnum
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * ECS 제어면(`DescribeTasks`)의 `desiredStatus` 를 봅니다. 태스크 메타데이터 v4 의 `DesiredStatus` 는 SIGTERM 무렵에야
 * 바뀌어 ALB 가 해제 지연(60초) 끝에 소켓을 끊은 뒤입니다. ECS 밖이면 항상 `false` 입니다.
 */
@Component
class EcsTaskMetadataClient(
    private val objectMapper: ObjectMapper,
    private val baseUri: String,
    private val targetGroupArn: String,
    private val ecsFor: (Region) -> EcsClient,
    private val elbFor: (Region) -> ElasticLoadBalancingV2Client,
) : TaskMetadataPort {
    @Autowired
    constructor(
        objectMapper: ObjectMapper,
        @Value("\${ECS_CONTAINER_METADATA_URI_V4:}") baseUri: String,
        @Value("\${ALB_TARGET_GROUP_ARN:}") targetGroupArn: String,
    ) : this(
        objectMapper,
        baseUri,
        targetGroupArn,
        { EcsClient.builder().region(it).overrideConfiguration(::shortTimeouts).build() },
        { ElasticLoadBalancingV2Client.builder().region(it).overrideConfiguration(::shortTimeouts).build() },
    )

    private val http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build()

    private data class Self(val cluster: String, val taskArn: String, val ip: String?)

    @Volatile
    private var self: Self? = null

    private val region by lazy { Region.of(requireNotNull(self).taskArn.split(':')[3]) }
    private val ecs by lazy { ecsFor(region) }
    private val elb by lazy { elbFor(region) }

    override val taskId: String? by lazy {
        runCatching { self()?.taskArn?.substringAfterLast('/') }.getOrNull() ?: System.getenv("HOSTNAME")
    }

    override fun isStopping(): Boolean {
        val me = self() ?: return false
        val task = ecs.describeTasks { it.cluster(me.cluster).tasks(me.taskArn) }.tasks().singleOrNull() ?: return false
        return task.desiredStatus() == "STOPPED"
    }

    override fun isOutOfLoadBalancer(): Boolean {
        if (targetGroupArn.isBlank()) return true
        val me = self() ?: return true
        val ip = requireNotNull(me.ip) { "태스크 메타데이터에 IPv4 주소가 없습니다" }
        val mine = elb.describeTargetHealth { it.targetGroupArn(targetGroupArn) }
            .targetHealthDescriptions()
            .singleOrNull { it.target().id() == ip }
            ?: return true
        return mine.targetHealth().state() == TargetHealthStateEnum.DRAINING
    }

    private fun self(): Self? {
        self?.let { return it }
        if (baseUri.isBlank()) return null
        val request = HttpRequest.newBuilder(URI.create("$baseUri/task")).timeout(TIMEOUT).GET().build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() != 200) return null
        val body = objectMapper.readTree(response.body())
        val cluster = body.path("Cluster").asString().ifBlank { return null }
        val taskArn = body.path("TaskARN").asString().ifBlank { return null }
        // awsvpc 라 태스크의 컨테이너는 ENI 하나를 나눠 쓰고, ALB 대상 그룹(ip 형)이 이 주소로 등록합니다
        val ip = body.findValue("IPv4Addresses")?.firstOrNull()?.asString()
        return Self(cluster, taskArn, ip).also { self = it }
    }

    private companion object {
        fun shortTimeouts(builder: ClientOverrideConfiguration.Builder) {
            builder.apiCallAttemptTimeout(TIMEOUT).apiCallTimeout(API_TIMEOUT)
        }

        val TIMEOUT: Duration = Duration.ofSeconds(1)
        val API_TIMEOUT: Duration = Duration.ofSeconds(2)
    }
}
