package com.heymoa.support

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import java.io.File

/**
 * `presentation` 은 **바깥이 우리를 부르는 자리**고 `infra` 는 **우리가 바깥을 부르는 자리**다.
 * 그 구분을 지키는 것이 아무것도 없어서 스케줄러 여섯과 큐 리스너가 `infra` 로 흘러가 있었다.
 *
 * 애너테이션이 곧 「누가 부르나」다 — 사람이면 `api`, 소켓이면 `ws`, 시계면 `scheduler`,
 * 큐면 `consumer`. **그것만 본다.** 의존 방향 전체를 보지는 않는다. 그건 ArchUnit 의 일인데,
 * 의존성을 하나 사서 들일 만큼 층이 복잡하지 않다.
 *
 * 줄 맨 앞의 애너테이션만 센다 — KDoc 안에서 `@Scheduled` 를 설명하는 줄은 `*` 로 시작해서
 * 안 걸린다.
 */
class PackageLayoutTest :
    DescribeSpec({
        val sources = File("src/main/kotlin").walk().filter { it.isFile && it.extension == "kt" }.toList()
        require(sources.isNotEmpty()) { "src/main/kotlin 에서 소스를 못 찾았습니다." }

        /**
         * 인터셉터가 자기 구독 목록을 30초마다 되검증하는 내부 루프다. 바깥이 부르는 드라이버가
         * 아니라 구현 세부라서 STOMP 배선 옆에 남는다.
         */
        val knownExceptions = setOf("NoteTopicSubscriptionInterceptor.kt")

        listOf(
            Triple("@Scheduled", "/presentation/scheduler/", "시계가 부른다"),
            Triple("@SqsListener", "/presentation/consumer/", "큐가 부른다"),
            Triple("@RestController", "/presentation/api/", "사람이 HTTP 로 부른다"),
            Triple("@MessageMapping", "/presentation/ws/", "브라우저가 소켓으로 부른다"),
        ).forEach { (annotation, expected, who) ->
            describe("$annotation 이 달린 파일은") {
                it("$expected 아래에 있다 — $who") {
                    val declared = Regex("^[ \\t]*${Regex.escape(annotation)}[(\\s]", RegexOption.MULTILINE)
                    val misplaced = sources
                        .filter { it.name !in knownExceptions }
                        .filter { declared.containsMatchIn(it.readText()) }
                        .map { it.invariantSeparatorsPath }
                        .filterNot { it.contains(expected) }

                    withClue(
                        "$annotation 은 바깥이 우리를 부르는 자리라 $expected 에 있어야 하는데 " +
                            "여기 있습니다: $misplaced",
                    ) {
                        misplaced.shouldBeEmpty()
                    }
                }
            }
        }

        // 전용 풀은 「늦으면 외부 상한을 넘기는 것」을 공용 풀의 긴 작업에서 떼어 놓으려고 있다.
        // 배선이 풀려도 오류가 안 나고 조용히 늦어질 뿐이라, 컨텍스트를 띄워 보던 검사 대신
        // 여기서 본다 — 검사 프로파일에는 `@EnableScheduling` 이 없어 띄워도 아무것도 안 돈다.
        describe("@Scheduled 의 전용 풀은") {
            val scheduled = Regex("^[ \t]*@Scheduled\\(([^)]*)\\)", RegexOption.MULTILINE)
            val poolName = Regex("scheduler\\s*=\\s*\"?([A-Za-z_][A-Za-z0-9_]*)\"?")
            val references = sources.flatMap { file ->
                scheduled.findAll(file.readText())
                    .mapNotNull { poolName.find(it.groupValues[1])?.groupValues?.get(1) }
                    .map { file.name to it }
                    .toList()
            }
            val allSources = sources.joinToString("\n") { it.readText() }

            it("이름이 실제 빈을 가리킨다 — 오타는 기동에서만 터진다") {
                val unknown = references.filterNot { (_, pool) ->
                    Regex("@Bean\\(\"?$pool\"?\\)|fun $pool\\(").containsMatchIn(allSources)
                }

                withClue("이 scheduler 이름을 만드는 @Bean 이 없습니다: $unknown") { unknown.shouldBeEmpty() }
            }

            it("한 풀을 둘이 나눠 쓰지 않는다 — 나눠 쓰면 오류 없이 서로를 늦춘다") {
                val shared = references.groupBy { it.second }.filterValues { it.size > 1 }

                withClue("전용 풀을 여럿이 씁니다: $shared") { shared.keys.shouldBeEmpty() }
            }

            it("keepalive 와 outbox 는 공용 풀에 얹히지 않는다 — 거기엔 몇 분씩 무는 작업이 있다") {
                val dedicated = references.map { it.first }
                val fellBack = listOf("TranscriptionKeepaliveScheduler.kt", "OutboxPublishScheduler.kt")
                    .filterNot { it in dedicated }

                withClue("전용 풀 지정이 사라져 공용 풀로 떨어졌습니다: $fellBack") { fellBack.shouldBeEmpty() }
            }
        }

        // rule `architecture` 의 강한 규칙인데 「감지기는 리뷰뿐」이라고 적혀 있다. 여기서 본다.
        it("Service 가 다른 Service 를 주입받지 않는다 — 순환과 결합은 공유 로직을 Handler 로 내려 푼다") {
            val constructor = Regex("class\\s+\\w+Service\\s*\\(([^)]*)\\)")
            val injected = Regex("val\\s+\\w+:\\s*(\\w+Service)\\b")
            val violations = sources
                .filter { it.name.endsWith("Service.kt") }
                .flatMap { file ->
                    constructor.find(file.readText())
                        ?.let {
                            injected.findAll(it.groupValues[1]).map { dep ->
                                "${'$'}{file.name} → ${'$'}{dep.groupValues[1]}"
                            }
                        }
                        .orEmpty()
                }

            withClue("Service → Service 직접 주입입니다: ${'$'}violations") { violations.toList().shouldBeEmpty() }
        }

        // 시각을 얻는 방법이 갈리면 그 코드는 검사에서 시간을 못 고정한다. 만료·회전이 그 자리다.
        it("main 은 시각을 Clock 에서만 얻는다 — 도메인은 now 를 인자로 받는다") {
            val direct = sources
                .filter { it.readText().contains("Instant.now()") }
                .map { it.invariantSeparatorsPath }

            withClue("Instant.now() 를 직접 부릅니다. Clock 을 주입받으세요: ${'$'}direct") { direct.shouldBeEmpty() }
        }
    })
