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
    fun `명시 null 결과인 실제 비교 실패 원문을 그대로 읽습니다`() {
        val callback = reader.read(body) as ProjectAnalysisCallbackReader.Callback.ComparisonFailure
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
