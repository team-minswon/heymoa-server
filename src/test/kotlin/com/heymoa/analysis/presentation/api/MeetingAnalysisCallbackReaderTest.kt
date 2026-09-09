package com.heymoa.analysis.presentation.api

import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import io.hypersistence.tsid.TSID
import jakarta.validation.Validation
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test

class MeetingAnalysisCallbackReaderTest {
    private val mapper = jacksonObjectMapper()
    private val validator = Validation.buildDefaultValidatorFactory().validator
    private val reader =
        MeetingAnalysisCallbackReader(mapper, MeetingAnalysisResponseReader(mapper, validator), validator)

    @Test
    fun `인용 목록 원소의 TSID 형식도 validator 가 거절합니다`() {
        val body = callback()
        val context = body["regions"][0]["result"]["contexts"][0] as ObjectNode
        context.putArray("citations").add("ZZZZZZZZZZZZZ")
        val thrown = catchThrowable { reader.read(body.toString()) }
        assertThat(thrown).isInstanceOf(MeetingAnalysisResultInvalidException::class.java)
        assertThat((thrown as MeetingAnalysisResultInvalidException).reasons)
            .containsExactly(MeetingAnalysisRejectReason.CITATION_ID_INVALID)
    }

    @Test
    fun `깨진 규칙을 전부 모아 한 번에 돌려줍니다`() {
        val body = callback()
        val context = body["regions"][0]["result"]["contexts"][0] as ObjectNode
        context.put("explanation", " ").putArray("citations")
        val thrown = reader.runCatching {
            read(body.toString())
        }.exceptionOrNull() as MeetingAnalysisResultInvalidException
        assertThat(thrown.reasons).containsExactlyInAnyOrder(
            MeetingAnalysisRejectReason.EXPLANATION_BLANK,
            MeetingAnalysisRejectReason.PROPOSED_WITHOUT_CITATION,
        )
    }

    private fun callback(): ObjectNode = mapper.createObjectNode().apply {
        put("requestId", id()).put("runId", id()).put("noteId", id()).put("projectId", id())
        put("inputVersion", "v1").putNull("previousRunId").put("status", "TERMINAL")
        putArray("requestedRegions").add("RELATIONS")
        putArray("retainedResults")
        putArray("regions").addObject().apply {
            put("region", "RELATIONS").put("status", "SUCCEEDED").put("resultVersion", id())
            putObject("result").apply {
                putArray("relations")
                putArray("contexts").addObject().apply {
                    putObject("proposal").put("proposalId", id()).put("revision", 1)
                    put("explanation", "맥락").put("judgment", "PROPOSED")
                    putArray("citations").add(id())
                }
            }
        }
    }

    private fun id() = TSID.Factory.getTsid().toString()
}
