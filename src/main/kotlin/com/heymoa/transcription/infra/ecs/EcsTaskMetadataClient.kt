package com.heymoa.transcription.infra.ecs

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.ecs.EcsClient
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * 이 태스크가 곧 내려가나 — ECS 제어면(`DescribeTasks`)의 `desiredStatus`.
 *
 * 태스크 메타데이터 v4 의 `DesiredStatus` 는 쓰지 않는다. 운영에서 재 보니 에이전트가 멈춤을 받는 SIGTERM 무렵에야
 * 바뀌어, ALB 가 해제 지연(60초) 끝에 소켓을 끊은 뒤 18~29초였다. 제어면은 대상 해제를 시작할 때 이미 `STOPPED` 다
 * (docs PRO-51 qa.md 「드레인 신호 실측」). 메타데이터는 자기 클러스터와 태스크 ARN 을 알아내는 데만 쓴다.
 *
 * 주소가 없으면(ECS 밖) 항상 `false` 다.
 */
@Component
class EcsTaskMetadataClient(
    private val objectMapper: ObjectMapper,
    private val baseUri: String,
    private val ecsFor: (Region) -> EcsClient,
) {
    @Autowired
    constructor(
        objectMapper: ObjectMapper,
        @Value("\${ECS_CONTAINER_METADATA_URI_V4:}") baseUri: String,
    ) : this(objectMapper, baseUri, { region ->
        EcsClient.builder()
            .region(region)
            // 스케줄러 스레드를 오래 잡지 않는다. 놓친 한 번은 다음 주기가 받고, 끝내 못 받으면 브라우저 재연결이 받는다
            .overrideConfiguration { it.apiCallAttemptTimeout(TIMEOUT).apiCallTimeout(API_TIMEOUT) }
            .build()
    })

    private val http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build()

    private data class Self(val cluster: String, val taskArn: String)

    @Volatile
    private var self: Self? = null

    private val ecs by lazy { ecsFor(Region.of(requireNotNull(self).taskArn.split(':')[3])) }

    /**
     * 이 태스크의 id(`TaskARN` 의 끝). ECS 밖이면 호스트 이름이다 — docker 에서는 컨테이너 id 라 서버 둘을 가를 수 있다.
     * 로그 한 줄마다 부르므로 한 번만 묻는다.
     */
    val taskId: String? by lazy {
        runCatching { self()?.taskArn?.substringAfterLast('/') }.getOrNull() ?: System.getenv("HOSTNAME")
    }

    /** 제어면을 못 물으면 던진다. 드레인 여부를 추측하지 않는다 — 부르는 쪽이 이번 주기를 건너뛴다. */
    fun isStopping(): Boolean {
        val me = self() ?: return false
        val task = ecs.describeTasks { it.cluster(me.cluster).tasks(me.taskArn) }.tasks().singleOrNull() ?: return false
        return task.desiredStatus() == "STOPPED"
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
        return Self(cluster, taskArn).also { self = it }
    }

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(1)
        val API_TIMEOUT: Duration = Duration.ofSeconds(2)
    }
}
