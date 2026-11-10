package com.heymoa.common.presentation.api

import com.heymoa.support.RepoLayout
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty

/**
 * 예외 → `AppErrorType` 매핑은 `ErrorTypeMapping.kt` 의 `errorTypeOf` `when` 에 있다(APP-1540 에서 핸들러 파일에서 갈랐다). 도메인 예외가 HTTP 상태와 화면 문구를 든
 * presentation enum 을 모르게 두려는 선택이다(APP-662). 대가는 **새 예외를 만들고 `when` 을 안
 * 고쳐도 컴파일이 아무것도 안 알려 주는 것**이라, 그 빈자리를 여기서 메운다.
 *
 * 소스를 훑는다. 클래스패스를 뒤져 인스턴스를 만들어 넣어 보는 것보다 단순하고, 생성자 인자가
 * 제각각인 예외를 만들 필요가 없다.
 *
 * ### 훑을 때 조심하는 것
 *
 * 이 검사의 값은 **미래의 실수를 빨갛게 만드는 것**뿐이라, 놓치는 방향으로 틀리면 존재 이유가
 * 없어진다. 그래서 넷을 막는다.
 *
 * - **주석과 KDoc.** 분기를 주석 처리해도 이름은 남는다. 훑기 전에 지운다
 * - **다른 `when`.** 핸들러(`GlobalExceptionHandler.kt`)에는 로그 레벨과 응답 본문을 고르는 `when` 이 따로 있다. 거기에만 있는
 *   이름이 매핑으로 세어지면 안 되므로 매핑 파일의 `errorTypeOf` `when` 블록만 봅니다. 그 블록의 앞뒤 표지가 없으면
 *   (함수 이름이 바뀌면) 빈 문자열을 읽어 「훑기 자체가」 검사가 빨갛게 됩니다 — 파일 전체로 물러나지 않습니다
 * - **파일당 클래스 하나.** 한 파일에 예외가 둘이면 뒤엣것이 안 보인다. 전부 모은다
 * - **간접 상속.** `A : BaseException`, `B : A` 면 `B` 는 직접 상속이 아니다. 더 안 나올 때까지 잇는다
 */
class BaseExceptionMappingTest :
    DescribeSpec({
        val sources = RepoLayout.current.kotlinSources()

        val blockComment = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
        val lineComment = Regex("//[^\n]*")
        fun String.withoutComments(): String = blockComment.replace(this, "").let { lineComment.replace(it, "") }

        // 선언 형태가 제각각이라 정규식 하나로 파싱하지 않는다 — 생성자 인자에 `List<Enum<*>>` 나
        // `{ it.name }` 이 섞이면 어떤 한 방에도 걸린다. 대신 `: 부모(` 를 찾고 **거기서 뒤로 걸어**
        // 가장 가까운 `class 이름` 을 집는다. 파일에 예외가 둘이어도 각자 자기 것을 찾는다.
        val texts = sources.map { it.readText().withoutComments() }
        fun childrenOf(parents: Set<String>): Set<String> = texts.flatMap { text ->
            parents.flatMap { parent ->
                Regex(":\\s*$parent\\s*\\(").findAll(text).mapNotNull { match ->
                    Regex("\\bclass\\s+(\\w+)")
                        .findAll(text.substring(0, match.range.first))
                        .lastOrNull()
                        ?.groupValues
                        ?.get(1)
                }
            }
        }.toSet()

        // 간접 상속도 잇는다 — `A : BaseException`, `B : A` 면 B 도 이 매핑을 타야 한다.
        val subclasses = buildSet {
            var parents = setOf("BaseException")
            while (parents.isNotEmpty()) {
                val found = childrenOf(parents) - this
                addAll(found)
                parents = found
            }
        }

        val mapping = sources.single { it.name == "ErrorTypeMapping.kt" }.readText().withoutComments()
        // `errorTypeOf` 의 `when` 블록만 봅니다. 파일에 다른 선언이 더해져도 그 이름은 매핑이 아닙니다.
        val mappingBlock = mapping.substringAfter(
            "fun errorTypeOf(e: BaseException): AppErrorType = when (e) {",
            missingDelimiterValue = "",
        ).substringBefore("else -> AppErrorType.INTERNAL_SERVER_ERROR", missingDelimiterValue = "")
        val mapped = Regex("^\\s*is (\\w+Exception) ->", RegexOption.MULTILINE)
            .findAll(mappingBlock)
            .map { it.groupValues[1] }
            .toSet()

        describe("훑기 자체가") {
            it("예외와 분기를 실제로 찾는다 — 정규식이 조용히 0건이면 이 검사는 아무것도 안 지킨다") {
                subclasses.shouldNotBeEmpty()
                mapped.shouldNotBeEmpty()
            }
        }

        describe("BaseException 의 하위 클래스는") {
            it("전부 매핑 when 의 명시적 가지로 간다 — else 로 떨어지면 조용히 500 이 된다") {
                withClue("매핑 when 에 없는 예외: ${subclasses - mapped}") {
                    (subclasses - mapped).shouldBeEmpty()
                }
            }

            it("매핑 when 에 이미 없어진 예외가 남아 있지 않다") {
                withClue("하위 클래스가 아닌데 when 에 있는 이름: ${mapped - subclasses}") {
                    (mapped - subclasses).shouldBeEmpty()
                }
            }
        }
    })
