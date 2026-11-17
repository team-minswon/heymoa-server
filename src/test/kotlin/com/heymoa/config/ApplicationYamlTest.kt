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

private val SCHEDULED_PLACEHOLDER = "[Ss]tring = \"" + Regex.escape("\\\u0024{") + "([^}]+)}\""
private val ENV_PLACEHOLDER = Regex(Regex.escape("\u0024{") + "([A-Z][A-Z0-9_]*)}")

internal fun documents(): List<Map<String, Any?>> = YamlPropertySourceLoader()
    .load("application.yml", ClassPathResource("application.yml"))
    .filterIsInstance<EnumerablePropertySource<*>>()
    .map { source -> source.propertyNames.associateWith { source.getProperty(it) } }

internal fun documentOf(profile: String): Map<String, Any?> = documents().single { it[ON_PROFILE] == profile }

class ApplicationYamlTest :
    DescribeSpec({
        describe("application.yml 을 읽으면") {
            it("네 문서가 중복 키 없이 로드된다") {
                documents() shouldHaveSize 4
            }

            // `spring.profiles.active` 를 `on-profile` 이 붙은 문서 안에 쓰면 Boot 가 기동을 거부합니다.
            it("프로필을 켜는 것은 공통 문서 하나뿐이다") {
                val (common, profiled) = documents().partition { it[ON_PROFILE] == null }

                common.single()["spring.profiles.active"] shouldBe "local"
                profiled.forEach { it.keys shouldNotContain "spring.profiles.active" }
            }
        }

        describe("공통 문서는") {
            val common = documents().single { it[ON_PROFILE] == null }

            // HikariCP 는 범위를 벗어난 값에 던지지 않고 `validateNumerics()` 가 조용히 대체합니다(누수 감지는 꺼지고 대기는 30초).
            // 그래서 값이 아니라 Hikari 가 검증한 결과를 봅니다.
            it("Hikari 가 대기와 누수 감지를 조용히 되돌리지 않는다") {
                val config = HikariConfig().apply {
                    jdbcUrl = "jdbc:postgresql://검사용/없음"
                    connectionTimeout = (common["spring.datasource.hikari.connection-timeout"] as Int).toLong()
                    leakDetectionThreshold =
                        (common["spring.datasource.hikari.leak-detection-threshold"] as Int).toLong()
                }

                config.validate()

                config.leakDetectionThreshold shouldNotBe 0L
                config.connectionTimeout shouldBeLessThan 30_000L
            }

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

            it("Redis 연결 초기화 시한을 넉넉히 둔다") {
                common["spring.data.redis.timeout"] shouldBe "10s"
            }
        }

        describe("기동에서만 풀리는 것은") {
            // `@EnableScheduling` 이 `@Profile("!test")` 라 검사에는 `@Scheduled` 후처리기가 없습니다. 기본값 없는
            // placeholder 는 운영 기동에서 `Could not resolve placeholder` 로 처음 드러납니다.
            it("기본값 없는 @Scheduled 주기를 공통 문서가 전부 준다") {
                val common = documents().single { it[ON_PROFILE] == null }
                val declared = RepoLayout.current.kotlinSources().asSequence()
                    .flatMap { Regex(SCHEDULED_PLACEHOLDER).findAll(it.readText()) }
                    .map { it.groupValues[1] }
                    .filterNot { it.contains(':') }
                    .toSet()

                (declared - common.keys) shouldBe emptySet()
            }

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

        // 스프링은 잘못 적은 키를 조용히 무시합니다(`management.port` 는 없는 키입니다). 그래서 경로째로 못 박습니다.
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

            it("바닥을 깔지 않는다") {
                dev.keys.filterNot { it == ON_PROFILE } shouldContainExactlyInAnyOrder
                    listOf(
                        "management.server.port",
                        "management.endpoints.web.exposure.include",
                    )
            }
        }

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
