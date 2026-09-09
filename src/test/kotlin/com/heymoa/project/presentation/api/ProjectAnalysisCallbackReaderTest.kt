package com.heymoa.project.presentation.api

import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test

class ProjectAnalysisCallbackReaderTest {
    private val mapper = jacksonObjectMapper()
    private val reader = ProjectAnalysisCallbackReader(mapper, ProjectSummaryCallbackReader(mapper))
    private val body = requireNotNull(
        javaClass.getResource("/fixtures/project-comparison-exchange/callback.json"),
    ).readText()

    @Test
    fun `성공 비교의 생략 효과와 명시 해제는 원문을 보존합니다`() {
        val success = requireNotNull(
            javaClass.getResource("/fixtures/project-ready-comparison-exchange/callback.json"),
        ).readText()
        val callback = reader.read(success) as ProjectAnalysisCallbackReader.Callback.Comparison
        assertThat(callback.command.callbackBody).isEqualTo(success)
        assertThat(callback.command.claims?.review).hasSize(2)
        val future = mapper.readTree(success) as ObjectNode
        (future["result"]["relations"][0] as ObjectNode)
            .put("kind", "FUTURE_RELATION").put("label", "생성 당시 이름").put("definitionVersion", 17)
        val futureRaw = future.toString()
        assertThat((reader.read(futureRaw) as ProjectAnalysisCallbackReader.Callback.Comparison).command.callbackBody)
            .isEqualTo(futureRaw)
        val cleared = mapper.readTree(success) as ObjectNode
        (cleared["result"]["updates"][0] as ObjectNode).putNull("assigneeText").putNull("dueText")
        val raw = cleared.toString()
        assertThat(
            (reader.read(raw) as ProjectAnalysisCallbackReader.Callback.Comparison).command.callbackBody,
        ).isEqualTo(raw)
        for (field in listOf("content", "current", "taskStatus")) {
            val invalid = cleared.deepCopy()
            (invalid["result"]["updates"][0] as ObjectNode).putNull(field)
            assertThat(catchThrowable { reader.read(invalid.toString()) }).describedAs(field)
                .isInstanceOf(ProjectAnalysisResultInvalidException::class.java)
        }
        val invalid = cleared.deepCopy()
        (invalid["result"]["updates"][0] as ObjectNode).put("current", "false")
        assertThat(
            catchThrowable {
                reader.read(invalid.toString())
            },
        ).isInstanceOf(ProjectAnalysisResultInvalidException::class.java)
    }

    @Test
    fun `성공과 실패 모두 nullable 필드 자체의 누락을 거절합니다`() {
        val success = requireNotNull(
            javaClass.getResource("/fixtures/project-ready-comparison-exchange/callback.json"),
        ).readText()
        for (raw in listOf(body, success)) {
            for (field in listOf("result", "error", "resultVersion", "previousRunId")) {
                val invalid = (mapper.readTree(raw) as ObjectNode).apply { remove(field) }
                assertThat(catchThrowable { reader.read(invalid.toString()) }).describedAs(field)
                    .isInstanceOf(ProjectAnalysisResultInvalidException::class.java)
            }
        }
    }

    @Test
    fun `명시 null 결과인 실제 비교 실패 원문을 그대로 읽습니다`() {
        val callback = reader.read(body) as ProjectAnalysisCallbackReader.Callback.Comparison
        assertThat(callback.command.callbackBody).isEqualTo(body)
        assertThat(callback.command.execution.noteId).isEqualTo("0RJBD7YTCJM4M")
    }

    @Test
    fun `실패 결과와 충돌하는 본문과 누락 및 타입 변환을 거절합니다`() {
        val original = mapper.readTree(body) as ObjectNode
        val invalid = listOf(
            original.deepCopy().put("outcome", "SUCCEEDED"),
            original.deepCopy().put("status", "RUNNING"),
            original.deepCopy().put("purpose", "UNKNOWN"),
            original.deepCopy().put("resultVersion", "0RJBD7YTCJM4M"),
            original.deepCopy().apply { putObject("result") },
            original.deepCopy().put("result", false),
            original.deepCopy().apply { remove("result") },
            original.deepCopy().putNull("error"),
            original.deepCopy().put("noteId", 123),
            original.deepCopy().put("unexpected", true),
        )
        invalid.forEach {
            assertThat(catchThrowable { reader.read(it.toString()) })
                .describedAs("거절해야 하는 합성 본문: %s", it)
                .isInstanceOf(ProjectAnalysisResultInvalidException::class.java)
        }
    }
}
