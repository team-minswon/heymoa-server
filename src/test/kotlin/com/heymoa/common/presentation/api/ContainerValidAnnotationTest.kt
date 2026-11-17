package com.heymoa.common.presentation.api

import com.heymoa.support.RepoLayout
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize

/** 컨테이너 필드에 `@Valid` 를 달면 Hibernate Validator 가 요청마다 `HV000271` WARN 을 남겨, 요소 검증은 타입 인자(`List<@Valid X>`)에 답니다. */
class ContainerValidAnnotationTest :
    DescribeSpec({
        val blockComment = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
        val lineComment = Regex("//[^\n]*")

        val containerValid = Regex(
            "(?<![<\\w])@(?:field:|param:|get:)?Valid\\b(?:\\s*@[\\w:.]+(?:\\([^)]*\\))?)*" +
                "\\s*(?:val|var)?\\s*\\w+\\s*:\\s*(?:Mutable)?(?:List|Set|Map|Collection|Iterable|Array)\\b",
        )

        fun violations(text: String): List<String> = containerValid
            .findAll(lineComment.replace(blockComment.replace(text, ""), ""))
            .map { it.value.replace(Regex("\\s+"), " ") }
            .toList()

        it("검사가 컨테이너에 건 @Valid 는 잡고 타입 인자의 @Valid 는 넘긴다") {
            violations("data class A(@field:NotEmpty @field:Valid val xs: List<X>)") shouldHaveSize 1
            violations("data class A(\n    @field:Valid\n    val xs: Set<X> = emptySet(),\n)") shouldHaveSize 1
            violations("data class A(val xs: List<@Valid X>, @field:Valid val x: X)").shouldBeEmpty()
        }

        it("컨테이너 필드에 @Valid 를 달지 않는다 — List<@Valid X> 로 쓴다") {
            val found = RepoLayout.current.kotlinSources().flatMap { file ->
                violations(file.readText()).map { "${file.name}: $it" }
            }
            withClue("HV000271 경고가 난다. 타입 인자로 옮긴다") { found.shouldBeEmpty() }
        }
    })
