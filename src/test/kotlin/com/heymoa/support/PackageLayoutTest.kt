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
    })
