package com.heymoa.config

import com.heymoa.shared.application.TestTraffic
import com.heymoa.shared.application.Traffic
import com.heymoa.shared.infra.email.EmailProperties
import com.heymoa.support.RepoLayout
import com.zaxxer.hikari.HikariConfig
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.convert.support.DefaultConversionService
import org.springframework.core.env.EnumerablePropertySource
import org.springframework.core.io.ClassPathResource
import tools.jackson.databind.ObjectMapper

private const val ON_PROFILE = "spring.config.activate.on-profile"

/** `\u0024{키}` 에서 키를 뽑는다. 기본값(`:`)이 붙은 것은 부르는 쪽이 거른다. */
private val SCHEDULED_PLACEHOLDER = "[Ss]tring = \"" + Regex.escape("\\\u0024{") + "([^}]+)}\""
private val ENV_PLACEHOLDER = Regex(Regex.escape("\u0024{") + "([A-Z][A-Z0-9_]*)}")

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

            // **HikariCP 는 범위를 벗어난 값에 안 던진다.** `validateNumerics()` 가 경고 한 줄을
            // 남기고 조용히 대체한다 -- 누수 감지는 2초 미만이거나 `maxLifetime` 을 넘으면 **꺼지고**,
            // 대기는 250ms 미만이면 30초로 되돌아간다. 숫자를 되읽으면 그 조용한 무력화를 못 본다.
            // 그래서 값이 아니라 Hikari 가 검증한 **결과**를 본다.
            it("Hikari 가 대기와 누수 감지를 조용히 되돌리지 않는다") {
                val config = HikariConfig().apply {
                    jdbcUrl = "jdbc:postgresql://검사용/없음"
                    connectionTimeout = (common["spring.datasource.hikari.connection-timeout"] as Int).toLong()
                    leakDetectionThreshold =
                        (common["spring.datasource.hikari.leak-detection-threshold"] as Int).toLong()
                }

                config.validate()

                // 0 이면 Hikari 가 껐다는 뜻이다
                config.leakDetectionThreshold shouldNotBe 0L
                // 기본값 30초로 되돌아갔으면 풀 고갈이 그만큼 늦게 드러난다
                config.connectionTimeout shouldBeLessThan 30_000L
            }

            // `LoggingEmailSender` 가 matchIfMissing 이라, 키가 `email:` 밖으로 가거나 환경변수 이름이 바뀌면 기동 오류 없이
            // 운영 메일이 로그로만 빠진다
            it("메일 설정은 email 접두어에서 기존 환경변수를 읽는다") {
                common["email.enabled"] shouldBe "\${INVITATION_EMAIL_ENABLED:false}"
                common.keys.filter { it.startsWith("email.") } shouldContain "email.from"
                common.keys.filter { it.startsWith("email.") } shouldContain "email.region"
                common.keys.filter { it.startsWith("invitation.email.") } shouldBe emptyList()
                documents().filter { it[ON_PROFILE] != null }.forEach { doc ->
                    doc.keys.filter { it.startsWith("email.") || it.startsWith("invitation.email.") } shouldBe
                        emptyList()
                }
                EmailProperties::class.java.getAnnotation(ConfigurationProperties::class.java).prefix shouldBe "email"
            }

            it("Redis 명령 타임아웃을 둔다") {
                common["spring.data.redis.timeout"] shouldBe "2s"
            }
        }

        // **여기가 APP-670 이 다시 올 자리다.** 기동에서만 풀리는 것을 검사가 못 보는 모양이
        // 저장소에 셋 있었다 -- 리스너 애너테이션(이제 덮였다), 아래 둘이 남는다. 둘 다 파일을
        // 읽어 집합 차만 보므로 컨텍스트를 안 띄우고 컨텍스트 캐시를 안 가른다.
        describe("기동에서만 풀리는 것은") {
            // `@EnableScheduling` 이 `@Profile("!test")` 라, 검사에는 `@Scheduled` 를 읽는
            // 후처리기 자체가 없다. 기본값 없는 placeholder 는 운영 기동에서
            // `Could not resolve placeholder` 로 처음 드러난다. `TranscriptAnalysisPublishProperties`
            // 도 이 키를 안 받으므로 지금 지키는 것이 아무것도 없다.
            it("기본값 없는 @Scheduled 주기를 공통 문서가 전부 준다") {
                val common = documents().single { it[ON_PROFILE] == null }
                val declared = RepoLayout.current.kotlinSources().asSequence()
                    .flatMap { Regex(SCHEDULED_PLACEHOLDER).findAll(it.readText()) }
                    .map { it.groupValues[1] }
                    .filterNot { it.contains(':') } // 기본값이 붙은 것은 안 지켜도 뜬다
                    .toSet()

                (declared - common.keys) shouldBe emptySet()
            }

            // `application-test.yml` 이 같은 자리를 값으로 덮으므로, 공통 문서에 새 필수
            // 환경변수를 더하고 검사 yml 에 값만 채우면 **검사는 전부 초록이고 운영만 죽는다.**
            it("기본값 없는 환경변수를 taskdef 가 전부 준다") {
                val required = ENV_PLACEHOLDER
                    .findAll(RepoLayout.current.file("src/main/resources/application.yml").readText())
                    .map { it.groupValues[1] }
                    .toSet()
                val container = ObjectMapper()
                    .readTree(RepoLayout.current.file("deploy/ecs/taskdef.json"))
                    .path("containerDefinitions")[0]
                val supplied = listOf("environment", "secrets")
                    .flatMap { field -> container.path(field).toList() }
                    .map { entry -> entry.path("name").asString() }
                    .toSet()

                (required - supplied) shouldBe emptySet()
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

        // 목록 밖 시험 워크스페이스는 전부 user 로 잡혀 사용자 SLI 를 채운다 (APP-875). 운영 값은 이 기본값이다 --
        // 커밋된 태스크 정의에 METRICS_TEST_WORKSPACE_IDS 가 없다. 쉼표 문자열이 집합으로 갈리는 것까지 본다
        describe("prod 프로필은") {
            it("시험 워크스페이스 목록의 기본값을 TestTraffic 이 시험으로 가른다") {
                val raw = documentOf("prod")["app.metrics.test-workspace-ids"].toString()
                val ids = DefaultConversionService().convert(
                    raw.replace(Regex(Regex.escape("\u0024{") + "[A-Z_]+:([^}]*)}"), "$1"),
                    Set::class.java,
                )!!.map { it.toString() }.toSet()
                val traffic = TestTraffic(ids)

                listOf("0R1Q3TMN6P4QY", "0RSQB39CHT4ZV").forEach { traffic.of { it } shouldBe Traffic.TEST }
                traffic.of { "0R1Q2CDBEP4NP" } shouldBe Traffic.USER
            }
        }
    })
