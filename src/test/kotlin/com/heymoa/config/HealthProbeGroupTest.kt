package com.heymoa.config

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.availability.ApplicationAvailabilityBean
import org.springframework.boot.availability.AvailabilityChangeEvent
import org.springframework.boot.availability.LivenessState
import org.springframework.boot.availability.ReadinessState
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint
import org.springframework.boot.health.autoconfigure.actuate.endpoint.AvailabilityProbesAutoConfiguration
import org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointAutoConfiguration
import org.springframework.boot.health.autoconfigure.application.AvailabilityHealthContributorAutoConfiguration
import org.springframework.boot.health.autoconfigure.contributor.HealthContributorAutoConfiguration
import org.springframework.boot.health.autoconfigure.registry.HealthContributorRegistryAutoConfiguration
import org.springframework.boot.health.contributor.Health
import org.springframework.boot.health.contributor.HealthIndicator
import org.springframework.boot.health.contributor.Status
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.ConfigurableApplicationContext

/**
 * ECS 컨테이너 헬스체크 실패는 태스크를 죽이고 ALB 타겟그룹 실패는 교체로 이어지므로, 둘 다 공유 의존성(DB·Redis)을 보면 안 됩니다.
 * 컨테이너는 `liveness`, ALB 는 `readiness` 를 보고, 이 검사는 둘이 실제로 다르게 답하는지 봅니다.
 */
class HealthProbeGroupTest :
    DescribeSpec({
        val healthProperties = documentOf("prod")
            .filterKeys { it.startsWith("management.endpoint.health.") }
            .map { (key, value) -> "$key=$value" }
            .toTypedArray()

        fun runner(vararg downContributors: String) = listOf("db", "redis").fold(
            ApplicationContextRunner()
                .withConfiguration(
                    AutoConfigurations.of(
                        HealthContributorRegistryAutoConfiguration::class.java,
                        HealthContributorAutoConfiguration::class.java,
                        AvailabilityHealthContributorAutoConfiguration::class.java,
                        HealthEndpointAutoConfiguration::class.java,
                        AvailabilityProbesAutoConfiguration::class.java,
                    ),
                )
                .withPropertyValues(*healthProperties)
                .withBean(ApplicationAvailabilityBean::class.java),
        ) { acc, name ->
            val status = if (name in downContributors) Status.DOWN else Status.UP
            acc.withBean(name, HealthIndicator::class.java, { HealthIndicator { Health.status(status).build() } })
        }

        // `healthForPath` 는 그룹이 없으면 null 을 줍니다(Boot 4 의 JSpecify 표시를 Kotlin 이 nullable 로 읽습니다).
        fun HealthEndpoint.statusOf(group: String): Status =
            (healthForPath(group) ?: error("`$group` 그룹이 없습니다 — probes.enabled 가 꺼졌습니다")).status

        fun ConfigurableApplicationContext.started() = apply {
            AvailabilityChangeEvent.publish(this, LivenessState.CORRECT)
            AvailabilityChangeEvent.publish(this, ReadinessState.ACCEPTING_TRAFFIC)
        }

        describe("프로브가 갈려 있어서") {
            it("의존성이 멀쩡하면 셋 다 UP 이다") {
                runner().run { context ->
                    context.started()
                    val endpoint = context.getBean(HealthEndpoint::class.java)

                    endpoint.statusOf("liveness") shouldBe Status.UP
                    endpoint.statusOf("readiness") shouldBe Status.UP
                }
            }

            it("DB 가 죽어도 liveness 는 UP 이다 — 재시작으로 고쳐지는 문제가 아니다") {
                runner("db").run { context ->
                    context.started()
                    context.getBean(HealthEndpoint::class.java)
                        .statusOf("liveness") shouldBe Status.UP
                }
            }

            it("DB 가 죽어도 readiness 는 UP 이다 — 공유 의존성이라 떼어도 옮길 곳이 없다") {
                runner("db").run { context ->
                    context.started()
                    context.getBean(HealthEndpoint::class.java)
                        .statusOf("readiness") shouldBe Status.UP
                }
            }

            it("Redis 가 죽어도 liveness 와 readiness 는 UP 이다") {
                runner("redis").run { context ->
                    context.started()
                    val endpoint = context.getBean(HealthEndpoint::class.java)

                    endpoint.statusOf("liveness") shouldBe Status.UP
                    endpoint.statusOf("readiness") shouldBe Status.UP
                }
            }

            it("트래픽을 거절하는 중이면 readiness 는 UP 이 아니다") {
                runner().run { context ->
                    context.started()
                    AvailabilityChangeEvent.publish(context, ReadinessState.REFUSING_TRAFFIC)
                    context.getBean(HealthEndpoint::class.java)
                        .statusOf("readiness") shouldNotBe Status.UP
                }
            }
        }
    })
