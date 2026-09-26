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
 * **의존성이 죽었을 때 무엇이 태스크를 죽이고 무엇이 트래픽만 떼는가**를 지킨다.
 *
 * ECS 컨테이너 헬스체크는 실패하면 **태스크를 죽이고**, ALB 타겟그룹은 실패하면 LB 에서
 * 뗀 뒤 ECS 가 **교체한다.** 그래서 둘 다 공유 의존성(DB·Redis)을 보면 안 된다 -- DB 가
 * 흔들릴 때 멀쩡한 태스크가 전부 같이 갈려 나간다. 재시작으로 고쳐지는 문제가 아니다.
 *
 * 그래서 컨테이너는 `liveness`, ALB 는 `readiness` 를 본다. 이 검사는 **그 둘이 실제로
 * 다르게 답하는지**를 본다.
 *
 * yml 을 되읽지 않는다 -- prod 문서의 `management.endpoint.health.*` 를 **실제로 먹여서**
 * 스프링이 만드는 그룹에 물어본다. 그래서 `include` 를 잘못 적거나 `probes.enabled` 를
 * 끄면 빨개진다.
 *
 * 컨텍스트 캐시를 늘리지 않으려고 `@SpringBootTest` 가 아니라 `ApplicationContextRunner`
 * 를 쓴다 (rule `testing`).
 */
class HealthProbeGroupTest :
    DescribeSpec({
        val healthProperties = documentOf("prod")
            .filterKeys { it.startsWith("management.endpoint.health.") }
            .map { (key, value) -> "$key=$value" }
            .toTypedArray()

        // 운영에서 집계에 들어가는 이름 그대로 등록한다 — Spring 이 붙이는 이름이
        // `db`·`redis` 이고, readiness 의 `include` 가 그 이름을 가리킨다.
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
                // liveness·readiness 인디케이터가 이것을 읽는다. 자동설정 이름을 추측하지 않고 직접 둔다.
                .withBean(ApplicationAvailabilityBean::class.java),
        ) { acc, name ->
            val status = if (name in downContributors) Status.DOWN else Status.UP
            acc.withBean(name, HealthIndicator::class.java, { HealthIndicator { Health.status(status).build() } })
        }

        // `healthForPath` 는 그룹이 없으면 null 을 준다 (Boot 4 의 JSpecify 표시를 Kotlin 이
        // nullable 로 읽는다). probes 가 꺼져 그룹 자체가 사라지는 것도 실패로 잡는다.
        fun HealthEndpoint.statusOf(group: String): Status =
            (healthForPath(group) ?: error("`$group` 그룹이 없습니다 — probes.enabled 가 꺼졌습니다")).status

        // 기동을 마친 앱을 흉내 낸다. 이 둘이 없으면 `LivenessState` 가 `BROKEN`,
        // `ReadinessState` 가 `REFUSING_TRAFFIC` 인 기동 직전 상태라 전부 DOWN 이다.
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

            // 이것이 이 검사의 이유다. liveness 에 `db` 가 들어가면 여기서 빨개진다.
            it("DB 가 죽어도 liveness 는 UP 이다 — 재시작으로 고쳐지는 문제가 아니다") {
                runner("db").run { context ->
                    context.started()
                    context.getBean(HealthEndpoint::class.java)
                        .statusOf("liveness") shouldBe Status.UP
                }
            }

            // **readiness 실패가 곧 교체다.** ECS 서비스는 ALB 가 unhealthy 로 본 태스크를 갈아 치운다.
            // DB 는 두 태스크가 같이 쓰므로 여기에 넣으면 RDS 페일오버 90초가 두 태스크를 동시에
            // 죽이고 진행 중인 녹음을 전부 끊는다 (09-25 운영, 158초 공백).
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

            // graceful shutdown 이 이 상태를 내린다. 이것까지 빠지면 배포 드레인이 안 된다.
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
