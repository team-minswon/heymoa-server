package com.heymoa.note.presentation.ws

import com.heymoa.support.RepoLayout
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe

/**
 * `NoteTopicEvent` 는 sealed 가 아니고 구현체가 노트·분석·제안에 흩어져 있다. 변환부
 * (`NoteTopicMessageMapper.from`)의 마지막 분기는 `error` 라서, 구현체를 더하고 변환을 빠뜨려도
 * 컴파일은 통과하고 **발행하는 순간** 터진다 (APP-970). 그 빈자리를 소스를 훑어 메운다.
 *
 * `BaseExceptionMappingTest` 와 같은 방식이다 — 주석을 지우고, 선언 머리의 `: 부모` 에서 거슬러 올라가
 * 간접 구현(`interface A : NoteTopicEvent`, `class B : A`)까지 잇는다. 클래스 선언 머리 밖의 `: 타입`
 * (매개변수·프로퍼티 타입)은 구현으로 세지 않는다.
 */
class NoteTopicEventCoverageTest :
    DescribeSpec({
        val blockComment = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
        val lineComment = Regex("//[^\n]*")
        fun String.withoutComments(): String = blockComment.replace(this, "").let { lineComment.replace(it, "") }

        data class Declared(val name: String, val isInterface: Boolean, val parents: Set<String>)

        // 선언 머리 = `class|interface 이름` 부터 본문 `{` 직전(또는 다음 선언)까지. 괄호 밖의 `: 부모` 를 모두 모은다.
        fun declarations(text: String): List<Declared> {
            val starts = Regex("\\b(class|interface)\\s+(\\w+)").findAll(text).toList()
            return starts.map { start ->
                var depth = 0
                val header = StringBuilder()
                for (c in text.substring(start.range.last + 1)) {
                    if (c == '(') depth++
                    if (c == ')') depth--
                    if (c == '{' && depth == 0) break
                    if (depth == 0) header.append(c)
                }
                val parents = Regex(":\\s*([\\w.]+(?:\\s*,\\s*[\\w.]+)*)")
                    .findAll(header.toString())
                    .flatMap { it.groupValues[1].split(',').map { p -> p.trim().substringAfterLast('.') } }
                    .toSet()
                Declared(start.groupValues[2], start.groupValues[1] == "interface", parents)
            }
        }

        /** 소스 텍스트들에서 `NoteTopicEvent` 를 (간접으로라도) 구현하는 구체 클래스 이름 전부. */
        fun concreteEvents(texts: List<String>): Set<String> {
            val all = texts.flatMap { declarations(it.withoutComments()) }
            val events = mutableSetOf("NoteTopicEvent")
            do {
                val grown = all.filter { it.name !in events && it.parents.any { p -> p in events } }
                events += grown.map { it.name }
            } while (grown.isNotEmpty())
            return all.filter { !it.isInterface && it.name in events }.map { it.name }.toSet()
        }

        /** 변환부 `when` 이 다루는 이벤트 이름. */
        fun mapped(mapperSource: String): Set<String> = Regex("^\\s*is (\\w+) ->", RegexOption.MULTILINE)
            .findAll(
                mapperSource.withoutComments()
                    .substringAfter("class NoteTopicMessageMapper")
                    .substringAfter("fun from(event: NoteTopicEvent)"),
            ).map { it.groupValues[1] }.toSet()

        describe("노트 토픽 이벤트 구현체는") {
            val sources = RepoLayout.current.kotlinSources()
            val texts = sources.map { it.readText() }
            val mapperSource = sources.single { it.name == "NoteTopicEventListener.kt" }.readText()

            it("전부 변환부에 있다") {
                val events = concreteEvents(texts)
                events.shouldNotBeEmpty()
                events shouldContain "NoteTranscriptFinalEvent"
                events shouldContain "RelationChangedEvent"
                withClue("변환부에 없는 노트 토픽 이벤트: ${events - mapped(mapperSource)}") {
                    (events - mapped(mapperSource)).shouldBeEmpty()
                }
            }
        }

        describe("전수 판정은") {
            val mapperSource = """
                class NoteTopicMessageMapper {
                    fun from(event: NoteTopicEvent): NoteTopicMessage = when (event) {
                        is AEvent -> x
                        else -> error("")
                    }
                }
            """.trimIndent()
            val sources = listOf(
                "interface NoteTopicEvent { val noteId: String }",
                "interface StateEvent : NoteTopicEvent",
                "data class AEvent(override val noteId: String) : NoteTopicEvent",
                "data class BEvent(\n    override val noteId: String,\n) :\n    StateEvent {\n}",
                "class Holder(val e: NoteTopicEvent) { fun f(event: NoteTopicEvent) {} }",
            )

            it("변환부에서 빠진 구현체의 이름을 낸다 — 간접 구현도 잇고 매개변수 타입은 세지 않는다") {
                concreteEvents(sources) - mapped(mapperSource) shouldBe setOf("BEvent")
            }
        }
    })
