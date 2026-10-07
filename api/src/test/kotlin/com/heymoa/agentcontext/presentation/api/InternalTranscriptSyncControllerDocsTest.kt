package com.heymoa.agentcontext.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentcontext.application.GetInternalTranscriptSegmentsService
import com.heymoa.agentcontext.application.GetInternalTranscriptUpdatesService
import com.heymoa.agentcontext.application.dto.InternalNoteTranscriptSegments
import com.heymoa.agentcontext.application.dto.InternalTranscriptSegmentProjection
import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class InternalTranscriptSyncControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var updatesService: GetInternalTranscriptUpdatesService

    @Autowired
    private lateinit var segmentsService: GetInternalTranscriptSegmentsService

    @Test
    fun `transcript updates를 반환한다`() {
        every { updatesService(listOf(DocsFixtures.NOTE_ID)) } returns listOf(
            InternalTranscriptUpdateProjection(DocsFixtures.NOTE_ID, 8, true),
        )

        mockMvc.perform(
            get("/internal/v1/notes/transcript-cursors")
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("noteId", DocsFixtures.NOTE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.notes[0].noteId").value(DocsFixtures.NOTE_ID))
            .andExpect(jsonPath("$.data.notes[0].maxSequence").value(8))
            .andDo(
                document(
                    identifier = "getInternalTranscriptUpdates_Success",
                    resourceDetails = internalResource(
                        UPDATES_SUMMARY,
                        UPDATES_DESCRIPTION,
                        "InternalTranscriptUpdatesResponse",
                    ),
                    snippets = arrayOf(
                        queryParameters(followedNoteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.notes").description("변경이 있는 노트 목록")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.notes[].noteId", "노트 식별자", DocsFixtures.NOTE_ID),
                                fieldWithPath("data.notes[].maxSequence").description("현재 확정 전사의 최대 sequence")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 0, example = 8),
                                fieldWithPath("data.notes[].meetingEnded").description("회의 종료 여부")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                                fieldWithPath("data.notes[].boundarySequence").description("종료 경계; 진행 중이면 null")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "int64",
                                        minimum = 0,
                                        example = 8,
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { updatesService(listOf(DocsFixtures.NOTE_ID)) }
    }

    @Test
    fun `따라가는 회의를 안 주면 진행 중 목록만 조회한다`() {
        every { updatesService(emptyList()) } returns emptyList()

        mockMvc.perform(
            get("/internal/v1/notes/transcript-cursors")
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.notes").isEmpty)

        verify(exactly = 1) { updatesService(emptyList()) }
    }

    @Test
    fun `따라가는 회의가 상한을 넘으면 400이다`() {
        val request = get("/internal/v1/notes/transcript-cursors")
            .header(TOKEN_HEADER, INTERNAL_TOKEN)
            .accept(MediaType.APPLICATION_JSON)
        repeat(InternalTranscriptSyncController.MAX_FOLLOWED_NOTES + 1) {
            request.queryParam("noteId", DocsFixtures.NOTE_ID)
        }

        mockMvc.perform(request)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getInternalTranscriptUpdates_BadRequest",
                    resourceDetails = internalResource(UPDATES_SUMMARY, UPDATES_DESCRIPTION, "AppErrorResponse"),
                    snippets = arrayOf(
                        queryParameters(followedNoteIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { updatesService(any()) }
    }

    private fun followedNoteIdParameter() = parameterWithName("noteId")
        .description(
            "진행 중 목록 밖이어도 상태를 받을 노트. `noteId=A&noteId=B` 로 반복하고 " +
                "최대 ${InternalTranscriptSyncController.MAX_FOLLOWED_NOTES}개입니다. 없는 노트는 응답에서 빠집니다",
        )
        .docsParameter(
            optional = true,
            maxItems = InternalTranscriptSyncController.MAX_FOLLOWED_NOTES,
            itemType = "string",
            itemPattern = DocsFixtures.TSID_PATTERN,
            itemExample = DocsFixtures.NOTE_ID,
            example = DocsFixtures.NOTE_ID,
        )

    @Test
    fun `transcript segments를 반환한다`() {
        every { segmentsService(DocsFixtures.NOTE_ID, 0, 100) } returns InternalNoteTranscriptSegments(
            segments = listOf(
                InternalTranscriptSegmentProjection(
                    segmentId = DocsFixtures.SEGMENT_ID,
                    sequence = 8,
                    text = "확정 전사 한 줄",
                    startedAtMs = 1_000,
                    endedAtMs = 2_000,
                    finalizedAt = Instant.parse("2026-08-25T01:02:03Z"),
                    speakerLabel = "A",
                ),
            ),
            meetingEnded = true,
            boundarySequence = 8,
        )

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/transcript", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("after", "0")
                .queryParam("limit", "100")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.segments[0].segmentId").value(DocsFixtures.SEGMENT_ID))
            .andExpect(jsonPath("$.data.segments[0].sequence").value(8))
            .andExpect(jsonPath("$.data.segments[0].endedAtMs").value(2_000))
            .andDo(
                document(
                    identifier = "getInternalTranscriptSegments_Success",
                    resourceDetails = internalResource(
                        SEGMENTS_SUMMARY,
                        SEGMENTS_DESCRIPTION,
                        "InternalTranscriptSegmentsResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            parameterWithName("after").description("이 sequence보다 큰 segment만 반환; 0 이상")
                                .docsParameter(optional = true, format = "int64", minimum = 0, example = 0),
                            parameterWithName("limit").description("반환 건수; 1..500, 기본 100")
                                .docsParameter(
                                    optional = true,
                                    format = "int32",
                                    minimum = 1,
                                    maximum = 500,
                                    example = 100,
                                ),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.segments").description("after 이후 확정 segment 목록")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.segments[].segmentId", "segment 식별자", DocsFixtures.SEGMENT_ID),
                                fieldWithPath("data.segments[].sequence").description("전사 sequence")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 8),
                                fieldWithPath("data.segments[].text").description("확정 전사 본문")
                                    .docsField(JsonFieldType.STRING, minLength = 1, example = "확정 전사 한 줄"),
                                fieldWithPath("data.segments[].startedAtMs").description("시작 시각(ms)")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 0, example = 1_000),
                                fieldWithPath("data.segments[].endedAtMs").description("종료 시각(ms)")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 0, example = 2_000),
                                instantField("data.segments[].finalizedAt", "segment 확정 시각"),
                                fieldWithPath("data.segments[].speakerLabel").description("화자 표시명; 없으면 null")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        contractRequired = true,
                                        example = "A",
                                    ),
                                fieldWithPath("data.meetingEnded").description("회의 종료 여부")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                                fieldWithPath("data.boundarySequence").description("종료 경계; 진행 중이면 null")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "int64",
                                        minimum = 0,
                                        example = 8,
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { segmentsService(DocsFixtures.NOTE_ID, 0, 100) }
    }

    @Test
    fun `transcript updates는 내부 토큰이 없으면 401이다`() {
        mockMvc.perform(get("/internal/v1/notes/transcript-cursors").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
            .andDo(
                document(
                    identifier = "getInternalTranscriptUpdates_Unauthorized",
                    resourceDetails = internalResource(UPDATES_SUMMARY, UPDATES_DESCRIPTION, "AppErrorResponse"),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )
    }

    @Test
    fun `transcript segments는 내부 토큰이 없으면 401이다`() {
        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/transcript", DocsFixtures.NOTE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
            .andDo(
                document(
                    identifier = "getInternalTranscriptSegments_Unauthorized",
                    resourceDetails = internalResource(SEGMENTS_SUMMARY, SEGMENTS_DESCRIPTION, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `transcript segments 입력 제약을 검증한다`() {
        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/transcript", "short")
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("after", "-1")
                .queryParam("limit", "501")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "getInternalTranscriptSegments_BadRequest",
                    resourceDetails = internalResource(SEGMENTS_SUMMARY, SEGMENTS_DESCRIPTION, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)),
                        queryParameters(
                            parameterWithName("after").description("0 이상")
                                .docsParameter(optional = true, format = "int64", minimum = 0),
                            parameterWithName("limit").description("1..500")
                                .docsParameter(optional = true, format = "int32", minimum = 1, maximum = 500),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { segmentsService(any(), any(), any()) }
    }

    private fun internalResource(summary: String, description: String, responseSchema: String) = resourceDetails()
        .tag("InternalTranscriptSync")
        .summary(summary)
        .description(description)
        .responseSchema(Schema(responseSchema))

    companion object {
        private const val TOKEN_HEADER = "X-Internal-Token"
        private const val INTERNAL_TOKEN = "test-internal-token"
        private const val UPDATES_SUMMARY = "AI 내부 — 전사 변경 탐색"
        private const val UPDATES_DESCRIPTION =
            "heymoa-ai가 새 전사 범위를 찾는 discovery 응답. X-Internal-Token 공유 시크릿 필요."
        private const val SEGMENTS_SUMMARY = "AI 내부 — 전사 segment 조회"
        private const val SEGMENTS_DESCRIPTION =
            "discovery 결과의 after 이후 확정 전사를 가져오는 recovery 경로. X-Internal-Token 공유 시크릿 필요."
    }
}
