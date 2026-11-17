package com.heymoa.common.presentation.api

import com.heymoa.support.RepoLayout
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty

class BaseExceptionMappingTest :
    DescribeSpec({
        val sources = RepoLayout.current.kotlinSources()

        val blockComment = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
        val lineComment = Regex("//[^\n]*")
        fun String.withoutComments(): String = blockComment.replace(this, "").let { lineComment.replace(it, "") }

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

        val subclasses = buildSet {
            var parents = setOf("BaseException")
            while (parents.isNotEmpty()) {
                val found = childrenOf(parents) - this
                addAll(found)
                parents = found
            }
        }

        val mapping = sources.single { it.name == "ErrorTypeMapping.kt" }.readText().withoutComments()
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
