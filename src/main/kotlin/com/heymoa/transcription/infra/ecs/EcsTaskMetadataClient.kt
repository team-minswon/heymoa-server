package com.heymoa.transcription.infra.ecs

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * 이 태스크가 멈추라는 지시를 받았나 — ECS 태스크 메타데이터 v4 의 `DesiredStatus`.
 * https://docs.aws.amazon.com/AmazonECS/latest/developerguide/task-metadata-endpoint-v4-fargate.html
 *
 * 태스크 안의 로컬 주소라 권한도 의존성도 안 는다. ALB 드레인(60초)이 SIGTERM(89~107초)보다 먼저 소켓을
 * 끊으므로 SIGTERM 을 기다리면 늦다. **이 값이 ALB 드레인 시작과 함께 바뀌는지는 재지 않았다** —
 * 늦으면 `elbv2:DescribeTargetHealth` 의 `draining` 으로 갈아 끼운다.
 *
 * 주소가 없으면(ECS 밖) 항상 `false` 다.
 */
@Component
class EcsTaskMetadataClient(
    private val objectMapper: ObjectMapper,
    @Value("\${ECS_CONTAINER_METADATA_URI_V4:}") private val baseUri: String,
) {
    private val http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build()

    /**
     * 이 태스크의 id(`TaskARN` 의 끝). ECS 밖이면 호스트 이름이다 — docker 에서는 컨테이너 id 라 서버 둘을 가를 수 있다.
     * 로그 한 줄마다 부르므로 한 번만 묻는다.
     */
    val taskId: String? by lazy {
        runCatching { taskArn()?.substringAfterLast('/') }.getOrNull() ?: System.getenv("HOSTNAME")
    }

    private fun taskArn(): String? {
        if (baseUri.isBlank()) return null
        val request = HttpRequest.newBuilder(URI.create("$baseUri/task")).timeout(TIMEOUT).GET().build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() != 200) return null
        return objectMapper.readTree(response.body()).path("TaskARN").asString().ifBlank { null }
    }

    fun isStopping(): Boolean {
        if (baseUri.isBlank()) return false
        val request = HttpRequest.newBuilder(URI.create("$baseUri/task")).timeout(TIMEOUT).GET().build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() != 200) return false
        return objectMapper.readTree(response.body()).path("DesiredStatus").asString() == "STOPPED"
    }

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(1)
    }
}
