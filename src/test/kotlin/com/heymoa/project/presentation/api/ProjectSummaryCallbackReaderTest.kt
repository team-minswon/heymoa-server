package com.heymoa.project.presentation.api

import com.heymoa.common.application.exception.AiResultInvalidException
import com.heymoa.project.domain.ProjectSummaryCompletion
import com.heymoa.project.infra.ai.ProjectAnalysisResponseReader
import jakarta.validation.Validation
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.jacksonMapperBuilder

class ProjectSummaryCallbackReaderTest {
    private fun read(body: String) = reader.read(REQUEST_ID, body)

    private val mapper = jacksonMapperBuilder().build()
    private val validator = Validation.buildDefaultValidatorFactory().validator
    private val reader =
        ProjectAnalysisCallbackReader(mapper, ProjectAnalysisResponseReader(mapper, validator), validator)
    private val body = requireNotNull(
        javaClass.getResource("/fixtures/project-summary-exchange/callback.json"),
    ).readText()

    @Test
    fun `실제 AI callback은 고정 타입과 성공 결과로 읽습니다`() {
        val command = read(body)
        assertThat(command.execution.runId).isEqualTo("0RJATYBDYGMNQ")
        assertThat(command.completion).isInstanceOf(ProjectSummaryCompletion.Succeeded::class.java)
        assertThat(command.callbackBody).isEqualTo(body)
    }

    @Test
    fun `옛 callback 의 requestId · noteId 는 받되 읽지 않고 요청 ID 는 경로를 쓴다`() {
        val original = mapper.readTree(body) as ObjectNode
        val legacy = original.deepCopy().put("requestId", "0RJATYBDYGMNZ").put("noteId", "0RJATYBDYGMNY")
        val current = original.deepCopy().apply { remove(listOf("requestId", "noteId")) }

        listOf(legacy, current).forEach {
            assertThat(read(it.toString()).execution.requestId).isEqualTo(REQUEST_ID)
        }
    }

    @Test
    fun `알 수 없는 상태와 필드 누락은 업무 처리 전에 거절합니다`() {
        val original = mapper.readTree(body) as ObjectNode
        val cases = listOf(
            original.deepCopy().put("status", "RUNNING"),
            original.deepCopy().put("purpose", "COMPARISON"),
            original.deepCopy().put("outcome", "UNKNOWN"),
            original.deepCopy().put("unexpected", true),
            original.deepCopy().put("inputVersion", 123),
            original.deepCopy().put("outcome", 0),
            original.deepCopy().apply { remove("resultVersion") },
            original.deepCopy().apply { (get("result") as ObjectNode).putNull("statements") },
        )
        cases.forEach { invalid ->
            assertThatThrownBy { read(invalid.toString()) }
                .isInstanceOfSatisfying(AiResultInvalidException::class.java) {
                    assertThat(it.analysisRequestId).isEqualTo(REQUEST_ID)
                }
        }
    }

    @Test
    fun `출처 revision을 누락하거나 소수를 보내도 정수로 추정하지 않습니다`() {
        val original = mapper.readTree(body) as ObjectNode
        for (revision in listOf("null", "1.5")) {
            val invalid = original.deepCopy()
            (invalid["result"]["statements"][0]["sources"][0] as ObjectNode)
                .set("revision", mapper.readTree(revision))
            assertThatThrownBy { read(invalid.toString()) }
                .isInstanceOfSatisfying(AiResultInvalidException::class.java) {
                    assertThat(it.fields.single()).startsWith("result.statements[0].sources[0].revision")
                }
        }
    }

    private companion object {
        const val REQUEST_ID = "0RJATYBDYGMNA"
    }
}
