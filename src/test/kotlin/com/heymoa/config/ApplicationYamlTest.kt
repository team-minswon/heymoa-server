package com.heymoa.config

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.env.EnumerablePropertySource
import org.springframework.core.io.ClassPathResource

private const val ON_PROFILE = "spring.config.activate.on-profile"

internal fun documents(): List<Map<String, Any?>> = YamlPropertySourceLoader()
    .load("application.yml", ClassPathResource("application.yml"))
    .filterIsInstance<EnumerablePropertySource<*>>()
    .map { source -> source.propertyNames.associateWith { source.getProperty(it) } }

internal fun documentOf(profile: String): Map<String, Any?> = documents().single { it[ON_PROFILE] == profile }

/**
 * prod 의 `spring:` 을 두 번 쓴 적이 있다. 로컬·검사는 그 파일을 안 읽어서 전부 초록이었고,
 * Fargate 에서 기동 15초 만에 `DuplicateKeyException` 으로 죽고 나서야 드러났다.
 * 네 프로필이 한 파일에 들어오면서 그 실수를 할 자리가 넷으로 늘었다 (APP-640).
 */
class ApplicationYamlTest :
    DescribeSpec({
        describe("application.yml 을 읽으면") {
            it("네 문서가 중복 키 없이 로드된다") {
                documents() shouldHaveSize 4
            }

            // `spring.profiles.active` 를 `on-profile` 이 붙은 문서 안에 쓰면 Boot 가 기동을
            // 거부한다. 첫 문서에만 있어야 한다.
            it("프로필을 켜는 것은 공통 문서 하나뿐이다") {
                val (common, profiled) = documents().partition { it[ON_PROFILE] == null }

                common.single()["spring.profiles.active"] shouldBe "local"
                profiled.forEach { it.keys shouldNotContain "spring.profiles.active" }
            }
        }

        // 기본값이면 풀 고갈이 30초 뒤에야 예외로 드러나고, 새는 커넥션은 영영 안 보인다.
        // Redis 는 60초를 기다리며 그동안 DB 트랜잭션이 커넥션을 쥔다. 키 이름을 하나 잘못 적으면
        // 스프링은 조용히 무시하므로 경로째로 못 박는다.
        describe("공통 문서는") {
            val common = documents().single { it[ON_PROFILE] == null }

            it("Hikari 대기와 누수 감지를 기본값보다 짧게 둔다") {
                common["spring.datasource.hikari.connection-timeout"] shouldBe 5000
                common["spring.datasource.hikari.leak-detection-threshold"] shouldBe 60000
            }

            it("Redis 명령 타임아웃을 둔다") {
                common["spring.data.redis.timeout"] shouldBe "2s"
            }
        }

        // 포트를 가른다고 인증이 풀리지는 않는다 -- 자식 컨텍스트가 부모의 필터 체인을 다시
        // 등록하므로, 여는 것은 `SecurityConfig.devActuatorSecurityFilterChain` 이다.
        // 포트를 떼는 것은 그 구멍을 인터넷에서 떼어 놓기 위해서다.
        //
        // 키 이름을 하나 잘못 적으면 스프링은 조용히 무시한다 -- `management.port` 는
        // 존재하지 않는 키다. 그래서 값이 아니라 경로째로 못 박는다.
        describe("dev 프로필은") {
            val dev = documentOf("dev")

            it("actuator 를 앱 포트에서 뗀다") {
                dev["management.server.port"] shouldBe 8081
            }

            it("이름이 죽은 환경변수를 잡을 만큼만 열고 값은 안 연다") {
                dev["management.endpoints.web.exposure.include"] shouldBe "health,info,env,configprops"
                dev.keys shouldNotContain "management.endpoint.env.show-values"
                dev.keys shouldNotContain "management.endpoint.configprops.show-values"
            }

            // 여기 뚫리면 `local` 을 벗어난 뜻이 없다. 주소·DB·시크릿은 환경이 준다.
            it("바닥을 깔지 않는다") {
                dev.keys.filterNot { it == ON_PROFILE } shouldContainExactlyInAnyOrder
                    listOf(
                        "management.server.port",
                        "management.endpoints.web.exposure.include",
                    )
            }
        }
    })
