package com.heymoa.common.presentation.api

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import java.io.File

/**
 * 예외 → `AppErrorType` 매핑은 핸들러의 `when` 에 있다. 도메인 예외가 HTTP 상태와 화면 문구를
 * 든 presentation enum 을 모르게 두려는 선택이다(APP-662). 대가는 **새 예외를 만들고 `when` 을
 * 안 고치면 아무것도 알려 주지 않는 것**이라, 그 빈자리를 여기서 메운다.
 *
 * 소스를 훑는다. 클래스패스 스캔 뒤 인스턴스를 만들어 핸들러에 넣어 보는 것보다 단순하고,
 * 생성자 인자가 제각각인 예외를 만들 필요가 없다.
 */
class BaseExceptionMappingTest :
    DescribeSpec({
        val sources = File("src/main/kotlin").walk().filter { it.isFile && it.extension == "kt" }.toList()
        require(sources.isNotEmpty()) { "src/main/kotlin 에서 소스를 못 찾았습니다." }

        val declaresSubclass = Regex(":\\s*BaseException\\(")
        val className = Regex("^(?:abstract |open )?class (\\w+)", RegexOption.MULTILINE)
        val subclasses = sources
            .filter { declaresSubclass.containsMatchIn(it.readText()) }
            .mapNotNull { className.find(it.readText())?.groupValues?.get(1) }
            .toSet()

        val handler = sources.single { it.name == "GlobalExceptionHandler.kt" }.readText()
        val mapped = Regex("is (\\w+Exception) ->").findAll(handler).map { it.groupValues[1] }.toSet()

        describe("BaseException 의 하위 클래스는") {
            it("전부 핸들러 when 의 명시적 가지로 간다 — else 로 떨어지는 것은 조용히 잘못된 상태 코드가 된다") {
                withClue("핸들러 when 에 없는 예외: ${subclasses - mapped}") {
                    (subclasses - mapped).shouldBeEmpty()
                }
            }

            it("핸들러 when 에 이미 없어진 예외가 남아 있지 않다") {
                withClue("하위 클래스가 아닌데 when 에 있는 이름: ${mapped - subclasses}") {
                    (mapped - subclasses).shouldBeEmpty()
                }
            }
        }
    })
