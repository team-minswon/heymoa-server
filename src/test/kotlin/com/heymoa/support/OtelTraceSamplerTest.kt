package com.heymoa.support

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.ObjectMapper

/**
 * 결제 PG 호출은 샘플링되지 않은 부모 아래에서 돌아 스팬이 버려집니다(`BillingPgHttpLog`). 부모 기준이 아닌 샘플러나 환경변수 설정을
 * 대체하는 설정 파일이 들어오면 경로의 빌링키가 추적(`url.full`)에 실리므로 배포 설정에서 막습니다.
 */
class OtelTraceSamplerTest {
    private val env: Map<String, String> = run {
        val docker = Regex("^ENV\\s+(OTEL_\\w+)=(\\S*)", RegexOption.MULTILINE)
            .findAll(RepoLayout.current.file("deploy/app/Dockerfile").readText())
            .map { it.groupValues[1] to it.groupValues[2] }
        val container = ObjectMapper().readTree(
            RepoLayout.current.file("deploy/ecs/taskdef.json"),
        ).path("containerDefinitions")[0]
        val task = listOf("environment", "secrets").flatMap { container.path(it).toList() }
            .map { it.path("name").asString() to it.path("value").asString() }
        (docker + task).toMap()
    }

    @Test
    fun `추적 샘플러는 부모 기준이고 설정 파일로 대체하지 않는다`() {
        val reason = "결제 PG 호출 경로의 빌링키가 추적에 실립니다(BillingPgHttpLog)"
        env["OTEL_TRACES_SAMPLER"]?.let { assertThat(it).withFailMessage(reason).startsWith("parentbased_") }
        assertThat(env).withFailMessage(reason).doesNotContainKey("OTEL_EXPERIMENTAL_CONFIG_FILE")
    }
}
