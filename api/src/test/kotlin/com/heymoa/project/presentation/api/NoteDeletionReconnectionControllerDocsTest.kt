package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.project.application.GetNoteDeletionReconnectionService
import com.heymoa.project.application.NoteDeletionReconnectionCodec
import com.heymoa.project.application.NoteDeletionReconnectionValidation
import com.heymoa.project.application.ReceiveNoteDeletionReconnectionService
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import io.mockk.just
import io.mockk.runs
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.payload.PayloadDocumentation.subsectionWithPath
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class NoteDeletionReconnectionControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var getInput: GetNoteDeletionReconnectionService

    @Autowired private lateinit var receive: ReceiveNoteDeletionReconnectionService

    @Autowired private lateinit var codec: NoteDeletionReconnectionCodec

    private fun fixture(name: String): String {
        val path = "/fixtures/note-deletion-reconnection-$name.json"
        return requireNotNull(javaClass.getResource(path)).readText()
    }
    private val id = "0HZX2K7M9Q4A1"

    @Test
    fun `그룹별 생존 입력을 보관한 JSON 그대로 조회한다`() {
        val body = fixture("input")
        every { getInput(id) } returns body
        val input = codec.readInput(body)
        NoteDeletionReconnectionValidation.validate(input, codec.readResult(fixture("result")))
        assertThat(codec.readInput(codec.writeInput(input))).isEqualTo(input)
        mockMvc.perform(
            get("/internal/v1/note-deletion-reconnections/{requestId}", id)
                .header("X-Internal-Token", "test-internal-token"),
        )
            .andExpect(status().isOk).andExpect(content().string(body))
            .andDo(
                document(
                    identifier = "getNoteDeletionReconnection_Success",
                    resourceDetails = inputResource().responseSchema(Schema("NoteDeletionReconnectionInput")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("requestId", "삭제 재연결 요청", id)),
                        responseFields(*inputFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 1) { getInput(id) }
    }

    @Test
    fun `없거나 무효화되거나 처리한 요청은 404다`() {
        every { getInput(id) } throws MeetingAnalysisRequestNotFoundException()
        mockMvc.perform(
            get("/internal/v1/note-deletion-reconnections/{requestId}", id)
                .header("X-Internal-Token", "test-internal-token"),
        )
            .andExpect(status().isNotFound)
            .andDo(
                document(
                    identifier = "getNoteDeletionReconnection_MeetingAnalysisRequestNotFoundException",
                    resourceDetails = inputResource().responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("requestId", "삭제 재연결 요청", id)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `연결 결과와 동일 재전달을 204로 받는다`() {
        val body = fixture("result")
        val expected = codec.readResult(body)
        every { receive(id, expected) } just runs
        repeat(2) {
            mockMvc.perform(
                post("/internal/v1/callbacks/note-deletion-reconnections/{requestId}", id)
                    .header("X-Internal-Token", "test-internal-token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body),
            )
                .andExpect(status().isNoContent)
                .andDo(
                    document(
                        identifier = "receiveNoteDeletionReconnection_Success",
                        resourceDetails = resultResource().requestSchema(Schema("NoteDeletionReconnectionResult")),
                        snippets = arrayOf(
                            pathParameters(tsidParameter("requestId", "삭제 재연결 요청", id)),
                            requestFields(*resultFields().toTypedArray()),
                        ),
                    ),
                )
        }
        verify(exactly = 2) { receive(id, expected) }
    }

    @Test
    fun `소멸했거나 다른 종류인 요청의 결과는 404로 거절한다`() {
        val body = fixture("result")
        val expected = codec.readResult(body)
        every { receive(id, expected) } throws MeetingAnalysisRequestNotFoundException()
        mockMvc.perform(
            post("/internal/v1/callbacks/note-deletion-reconnections/{requestId}", id)
                .header("X-Internal-Token", "test-internal-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("MEETING_ANALYSIS_REQUEST_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "receiveNoteDeletionReconnection_MeetingAnalysisRequestNotFoundException",
                    resourceDetails = resultResource().responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("requestId", "삭제 재연결 요청", id)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 1) { receive(id, expected) }
    }

    @Test
    fun `입력 판이 달라진 결과를 409로 거절한다`() {
        val body = fixture("result")
        every { receive(id, codec.readResult(body)) } throws
            MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.INPUT_INVALIDATED)
        mockMvc.perform(
            post("/internal/v1/callbacks/note-deletion-reconnections/{requestId}", id)
                .header("X-Internal-Token", "test-internal-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body),
        )
            .andExpect(status().isConflict)
            .andDo(
                document(
                    identifier = "receiveNoteDeletionReconnection_MeetingAnalysisRequestConflictException",
                    resourceDetails = resultResource().responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("requestId", "삭제 재연결 요청", id)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `전용 결과에 프로젝트 변경이나 새 안건 참조를 섞으면 거절한다`() {
        val body = fixture("result").replace(
            "\"errorCode\": null",
            "\"errorCode\": null, \"projectRelations\": []",
        )
        mockMvc.perform(
            post("/internal/v1/callbacks/note-deletion-reconnections/{requestId}", id)
                .header("X-Internal-Token", "test-internal-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body),
        )
            .andExpect(status().isBadRequest)
            .andDo(
                document(
                    identifier = "receiveNoteDeletionReconnection_BadRequest",
                    resourceDetails = resultResource().responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("requestId", "삭제 재연결 요청", id)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        verify(exactly = 0) { receive(any(), any()) }
    }

    private fun field(
        path: String,
        description: String,
        type: JsonFieldType,
        optional: Boolean = false,
    ): FieldDescriptor = fieldWithPath(path).description(description)
        .docsField(type, optional = optional, contractRequired = optional)

    private fun inputFields(): List<FieldDescriptor> {
        val fields = mutableListOf(
            tsidField("requestId", "요청 식별자", id),
            tsidField("projectId", "프로젝트", "0HZX2K7M9Q4A2"),
            field("inputVersion", "현재 사실의 SHA256 지문", JsonFieldType.STRING),
            field("groups", "논점별 영향 그룹", JsonFieldType.ARRAY),
            tsidField("groups[].groupId", "그룹 식별자", "0HZX2K7M9Q4A3"),
        )
        for (side in listOf("predecessors", "successors")) {
            val path = "groups[].$side"
            fields += field(path, "생존 항목 범위", JsonFieldType.ARRAY)
            fields += tsidField("$path[].noteId", "회의 식별자", "0HZX2K7M9Q4A4")
            for (key in listOf("proposalIds", "agendaIds")) {
                fields += fieldWithPath("$path[].$key").description("그룹에 속한 정본 항목 식별자")
                    .docsField(JsonFieldType.ARRAY, itemType = "string")
            }
        }
        fields += listOf(
            field("meetings", "그룹 범위의 생존 현재 사실", JsonFieldType.ARRAY),
            tsidField("meetings[].noteId", "생존 회의", "0HZX2K7M9Q4A4"),
            fieldWithPath("meetings[].startedAt").description("회의 시작 시각")
                .docsField(JsonFieldType.STRING, format = "date-time"),
            tsidField("meetings[].originalRequestId", "원본 일반 분석 요청", "0HZX2K7M9Q4AA")
                .docsField(JsonFieldType.STRING, nullable = true, optional = true),
            field("meetings[].proposals", "현재 명제 판", JsonFieldType.ARRAY),
            tsidField("meetings[].proposals[].proposalId", "명제", "0HZX2K7M9Q4A6"),
            fieldWithPath("meetings[].proposals[].revision").description("명제 판")
                .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1),
            fieldWithPath("meetings[].proposals[].kind").description("명제 종류")
                .docsField(
                    JsonFieldType.STRING,
                    enumValues = com.heymoa.shared.domain.ProposalKind.entries.map {
                        it.name
                    },
                ),
            field("meetings[].proposals[].content", "현재 명제 본문", JsonFieldType.STRING),
            fieldWithPath("meetings[].proposals[].status").description("명제 상태")
                .docsField(JsonFieldType.STRING, enumValues = listOf("OPEN", "CLOSED")),
            field("meetings[].proposals[].evidence", "현재 판 원본 인용", JsonFieldType.ARRAY),
            fieldWithPath("meetings[].proposals[].evidence[].sequence").description("발화 순서")
                .docsField(JsonFieldType.NUMBER, format = "int64"),
            field("meetings[].proposals[].evidence[].text", "원본 발화", JsonFieldType.STRING),
            field("meetings[].agendas", "확정 ID가 있는 현재 안건", JsonFieldType.ARRAY),
            tsidField("meetings[].agendas[].agendaId", "확정 안건", "0HZX2K7M9Q4A8"),
            fieldWithPath("meetings[].agendas[].ordinal").description("회의 안 정본 순서")
                .docsField(JsonFieldType.NUMBER, format = "int32", minimum = 0),
            field("meetings[].agendas[].title", "안건 제목", JsonFieldType.STRING),
            fieldWithPath("meetings[].agendas[].proposalIds").description("소속 현재 명제")
                .docsField(JsonFieldType.ARRAY, itemType = "string"),
        )
        return fields
    }

    private fun resultFields(): List<FieldDescriptor> {
        val fields = mutableListOf(
            tsidField("requestId", "입력과 같은 요청", id),
            field("inputVersion", "입력 지문 그대로", JsonFieldType.STRING),
            fieldWithPath("status").description("요청 전체 성공 또는 실패")
                .docsField(JsonFieldType.STRING, enumValues = listOf("SUCCEEDED", "FAILED")),
            field("groups", "모든 그룹 결과. 실패는 빈 배열", JsonFieldType.ARRAY),
            tsidField("groups[].groupId", "입력 그룹", "0HZX2K7M9Q4A3")
                .docsField(JsonFieldType.STRING, optional = true, contractRequired = true),
            fieldWithPath("errorCode").description("실패 시 오류 코드, 성공 시 null 또는 생략")
                .docsField(JsonFieldType.STRING, optional = true, nullable = true),
        )
        for (kind in listOf("meetingLinks", "conflicts", "agendaLinks")) {
            val path = "groups[].$kind"
            fields += field(path, "후속에서 엄격히 이른 선행으로 향하는 연결", JsonFieldType.ARRAY, true)
            for (side in listOf("source", "target")) {
                fields += field("$path[].$side", "기존 정본 끝점", JsonFieldType.OBJECT, true)
                fields += tsidField("$path[].$side.noteId", "생존 회의", "0HZX2K7M9Q4A4")
                    .docsField(JsonFieldType.STRING, optional = true, contractRequired = true)
                val key = if (kind == "agendaLinks") "agendaId" else "proposalId"
                fields += tsidField("$path[].$side.$key", "그룹 범위 안 정본 항목", "0HZX2K7M9Q4A6")
                    .docsField(JsonFieldType.STRING, optional = true, contractRequired = true)
                if (kind != "agendaLinks") {
                    fields += fieldWithPath("$path[].$side.revision").description("입력 명제 판 그대로")
                        .docsField(
                            JsonFieldType.NUMBER,
                            format = "int64",
                            minimum = 1,
                            optional = true,
                            contractRequired = true,
                        )
                }
            }
            if (kind != "agendaLinks") {
                fields += field("$path[].kind", "판정 관계 종류", JsonFieldType.STRING, true)
                fields += field("$path[].reason", "생존 근거로 판정한 이유", JsonFieldType.STRING, true)
                fields += fieldWithPath("$path[].evidenceSequences").description("출발 명제가 인용한 입력 발화 순서")
                    .docsField(JsonFieldType.ARRAY, itemType = "integer", optional = true, contractRequired = true)
            }
        }
        return fields
    }

    private fun inputResource() = resourceDetails().tag("NoteDeletionReconnection")
        .summary("AI 내부 — 삭제 재연결 입력")
        .description("기존 SQS에서 받은 requestId의 고정 생존 그룹 입력. X-Internal-Token 필요. 무효·처리완료·시한초과는404.")
    private fun resultResource() = resourceDetails().tag("NoteDeletionReconnection")
        .requestSchema(Schema("NoteDeletionReconnectionResult"))
        .summary("AI 내부 — 삭제 재연결 결과")
        .description("생존 그룹 연결을 원자 적용한다. 동일 중복204, 요청 소멸·종류 불일치404, 판 변경409, 범위 위반400.")
}
