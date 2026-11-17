package com.heymoa.support

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty

class PackageLayoutTest :
    DescribeSpec({
        val sources = RepoLayout.current.kotlinSources()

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

            it("전사 리스와 outbox 는 공용 풀에 얹히지 않는다 — 거기엔 몇 분씩 무는 작업이 있다") {
                val dedicated = references.map { it.first }
                val fellBack = listOf("TranscriptionLeaseScheduler.kt", "OutboxPublishScheduler.kt")
                    .filterNot { it in dedicated }

                withClue("전용 풀 지정이 사라져 공용 풀로 떨어졌습니다: $fellBack") { fellBack.shouldBeEmpty() }
            }
        }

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

        it("main 은 시각을 Clock 에서만 얻는다 — 도메인은 now 를 인자로 받는다") {
            val direct = sources
                .filter { it.readText().contains("Instant.now()") }
                .map { it.invariantSeparatorsPath }

            withClue("Instant.now() 를 직접 부릅니다. Clock 을 주입받으세요: ${'$'}direct") { direct.shouldBeEmpty() }
        }
    })
