package com.heymoa.diarization.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.diarization.application.AssignNoteSpeakerService
import com.heymoa.diarization.application.AssignNoteSpeakersService
import com.heymoa.diarization.application.AssignSegmentSpeakerService
import com.heymoa.diarization.application.dto.SegmentSpeaker
import com.heymoa.diarization.application.exception.ParticipantNotInNoteException
import com.heymoa.diarization.application.exception.SegmentNotDiarizedException
import com.heymoa.diarization.application.exception.SpeakerLabelNotFoundException
import com.heymoa.diarization.application.exception.TranscriptSegmentNotFoundException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.transcription.application.dto.NoteTranscript
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(SpeakerController::class)
class SpeakerControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var assignNoteSpeakerService: AssignNoteSpeakerService

    @MockkBean
    private lateinit var assignNoteSpeakersService: AssignNoteSpeakersService

    @MockkBean
    private lateinit var assignSegmentSpeakerService: AssignSegmentSpeakerService

    /**
     * 라벨 지정과 같은 검증인데 **계약에는 안 실려 있었다.** 열쇠 셋 중 둘 이상을 보내면
     * 400 인데, 그 응답을 계약에서 확인할 방법이 없으면 클라이언트가 코드를 열어 봐야 한다.
     */
    @Test
    @WithMockMember
    fun `발화 지정에 대상 열쇠를 둘 보내면 거절한다`() {
        assignSegment(
            """{"participantId":"${DocsFixtures.PARTICIPANT_ID}","userId":"${DocsFixtures.MEMBER_ID}"}""",
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "assignSegmentSpeaker_BadRequest",
                    resourceDetails = segmentResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter(), segmentIdParameter()),
                        requestFields(*segmentTargetFields().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { assignSegmentSpeakerService(any(), any(), any(), any(), any(), any()) }
    }

    /**
     * 화자를 한 명씩 지정하면 요청이 화자 수만큼 나가고, **중간에 실패하면 절반만 붙은 상태**가
     * 남는다. 한 트랜잭션으로 묶으면 전부 붙거나 아무것도 안 붙는다.
     */
    @Test
    @WithMockMember
    fun `화자 여럿을 한 번에 연결한다`() {
        every { assignNoteSpeakersService(any(), any(), any()) } returns diarization()

        mockMvc.perform(
            put("/v1/notes/{noteId}/speakers", DocsFixtures.NOTE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"assignments":[{"label":"$LABEL","participantId":"${DocsFixtures.PARTICIPANT_ID}"}]}""",
                ),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.speakers[0].assignedParticipantId").value(DocsFixtures.PARTICIPANT_ID))
            .andDo(
                document(
                    identifier = "assignNoteSpeakers_Success",
                    resourceDetails = resourceDetails()
                        .tag("Transcription")
                        .summary("화자 여럿을 한 번에 연결")
                        .description(
                            "본문에 실린 라벨만 바꾸는 멱등 벌크다. 여기 없는 라벨의 지정은 그대로 남는다 - " +
                                "전체 교체로 읽으면 「참석자 중에 없다」 확정을 지우게 되는데 그것을 되돌릴 API 가 없다. " +
                                "라벨 하나의 규칙은 단건 경로와 같고, 같은 본문을 두 번 보내면 결과가 같다.",
                        )
                        .requestSchema(Schema("AssignSpeakersRequest"))
                        .responseSchema(Schema("SpeakerListResponse")),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        requestFields(
                            fieldWithPath("assignments")
                                .description("라벨별 지정. 비어 있을 수 없고 같은 라벨을 두 번 보낼 수 없다")
                                .docsField(JsonFieldType.ARRAY),
                            fieldWithPath("assignments[].label")
                                .description("정규화된 화자 라벨")
                                .docsField(JsonFieldType.STRING, example = LABEL, pattern = "^[A-Z0-9]{1,8}$"),
                            *targetFields("assignments[].").toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*speakerFields().toTypedArray())
                                .toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `화자에 참석자를 연결한다`() {
        every {
            assignNoteSpeakerService(
                userId = DocsFixtures.MEMBER_ID,
                noteId = DocsFixtures.NOTE_ID,
                label = LABEL,
                targetParticipantId = DocsFixtures.PARTICIPANT_ID,
                targetUserId = null,
            )
        } returns diarization()

        assign("""{"participantId":"${DocsFixtures.PARTICIPANT_ID}"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.speakers[0].assignedParticipantId").value(DocsFixtures.PARTICIPANT_ID))
            .andDo(
                document(
                    identifier = "assignNoteSpeaker_Success",
                    resourceDetails = speakerResource("SpeakerListResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter(), labelParameter()),
                        requestFields(*targetFields().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*speakerFields().toTypedArray())
                                .toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    /** 이 이슈가 존재하는 이유 — 계정 없는 사람은 `userId` 로는 원리적으로 못 가리킨다. */
    @Test
    @WithMockMember
    fun `계정 없는 임시 참여자를 화자에 붙인다`() {
        every {
            assignNoteSpeakerService(
                userId = DocsFixtures.MEMBER_ID,
                noteId = DocsFixtures.NOTE_ID,
                label = LABEL,
                targetParticipantId = DocsFixtures.GUEST_PARTICIPANT_ID,
                targetUserId = null,
            )
        } returns diarization(guest = true)

        assign("""{"participantId":"${DocsFixtures.GUEST_PARTICIPANT_ID}"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.speakers[0].assignedParticipantId").value(DocsFixtures.GUEST_PARTICIPANT_ID))
            // **임시 참여자도 이름이 나온다.** 조인을 빼먹으면 여기가 null 이 되어
            // 「이름 안 붙임」과 화면에서 섞인다.
            .andExpect(jsonPath("$.data.speakers[0].assignedName").value(DocsFixtures.GUEST_NAME))
            .andExpect(jsonPath("$.data.speakers[0].confirmed").value(true))
    }

    /**
     * **계정으로 가리키는 길이 계약에 있다는 것을 지킨다.**
     *
     * 화자 후보가 워크스페이스 멤버 전원으로 넓어지면서 필요해졌다 — 아직 참여자가 아닌
     * 멤버에게는 가리킬 참여 기록이 **없다.** 서버가 같은 요청 안에서 참여자로 넣는다.
     *
     * 겸용 필드였던 시절의 잔재가 아니다. 뗄 필드가 아니라 남을 필드다.
     */
    @Test
    @WithMockMember
    fun `계정으로 가리켜도 화자가 연결된다`() {
        every {
            assignNoteSpeakerService(
                userId = DocsFixtures.MEMBER_ID,
                noteId = DocsFixtures.NOTE_ID,
                label = LABEL,
                targetParticipantId = null,
                targetUserId = DocsFixtures.MEMBER_ID,
            )
        } returns diarization()

        assign("""{"userId":"${DocsFixtures.MEMBER_ID}"}""")
            .andExpect(status().isOk)
            // **요청은 계정으로 가리켜도 응답은 참여 기록으로 답한다.** 요청의 `userId` 는
            // 남았고(아직 참여자가 아닌 멤버를 가리키는 열쇠다) 응답 쪽만 정리했다(APP-496).
            .andExpect(jsonPath("$.data.speakers[0].assignedParticipantId").value(DocsFixtures.PARTICIPANT_ID))
    }

    @Test
    @WithMockMember
    fun `participantId와 userId를 함께 보내면 거절한다`() {
        assign("""{"participantId":"${DocsFixtures.PARTICIPANT_ID}","userId":"${DocsFixtures.MEMBER_ID}"}""")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "assignNoteSpeaker_BadRequest",
                    resourceDetails = speakerResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter(), labelParameter()),
                        requestFields(*targetFields().toTypedArray()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        // 서로 다른 사람을 가리키면 서버가 고를 근거가 없다. 골라 버리면 화면이 본 것과
        // 저장된 것이 조용히 달라지므로 서비스에 닿기 전에 막는다.
        verify(exactly = 0) { assignNoteSpeakerService(any(), any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `참석자 아님으로 확정한다`() {
        // **셋 다 `null` 은 「모르겠다」가 아니다.** 미결정은 이 API 를 아직 안 부른 상태다
        every {
            assignNoteSpeakerService(
                userId = DocsFixtures.MEMBER_ID,
                noteId = DocsFixtures.NOTE_ID,
                label = LABEL,
                targetParticipantId = null,
                targetUserId = null,
            )
        } returns diarization(assigned = false)

        assign("""{"participantId":null}""")
            .andExpect(status().isOk)
            // `doesNotExist()` 를 쓰면 안 된다 — Spring 이 `null` 을 「없음」으로 쳐서
            // **계약과 반대인 단언이 통과한다.** 실제 payload 에는 키가 있고 값이 null 이다.
            .andExpect(jsonPath("$.data.speakers[0].assignedParticipantId").isEmpty)
            .andExpect(jsonPath("$.data.speakers[0].confirmed").value(true))
    }

    @Test
    @WithMockMember
    fun `없는 화자 라벨은 찾을 수 없다`() {
        every { assignNoteSpeakerService(any(), any(), any(), any(), any()) } throws SpeakerLabelNotFoundException()

        assign("""{"participantId":null}""")
            .andExpect(status().isNotFound)
            .andDo(
                document(
                    identifier = "assignNoteSpeaker_SpeakerLabelNotFoundException",
                    resourceDetails = speakerResource("AppErrorResponse"),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `이 회의의 참석자가 아닌 사람은 연결할 수 없다`() {
        // 403 과 가르는 이유는 **사용자가 할 일이 다르기 때문**이다
        every { assignNoteSpeakerService(any(), any(), any(), any(), any()) } throws ParticipantNotInNoteException()

        assign("""{"participantId":"${DocsFixtures.GUEST_PARTICIPANT_ID}"}""")
            .andExpect(status().isUnprocessableContent)
            .andDo(
                document(
                    identifier = "assignNoteSpeaker_ParticipantNotInNoteException",
                    resourceDetails = speakerResource("AppErrorResponse"),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )
    }

    // ── 발화 단위 지정 ───────────────────────────────────────────────────────────

    @Test
    @WithMockMember
    fun `발화 하나에만 참석자를 붙인다`() {
        every {
            assignSegmentSpeakerService(
                userId = DocsFixtures.MEMBER_ID,
                noteId = DocsFixtures.NOTE_ID,
                segmentId = DocsFixtures.SEGMENT_ID,
                targetParticipantId = DocsFixtures.PARTICIPANT_ID,
            )
        } returns SegmentSpeaker(DocsFixtures.SEGMENT_ID, DocsFixtures.PARTICIPANT_ID)

        assignSegment("""{"participantId":"${DocsFixtures.PARTICIPANT_ID}"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.assignedParticipantId").value(DocsFixtures.PARTICIPANT_ID))
            .andDo(
                document(
                    identifier = "assignSegmentSpeaker_Success",
                    resourceDetails = segmentResource("SegmentSpeakerResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter(), segmentIdParameter()),
                        requestFields(*segmentTargetFields().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*segmentSpeakerFields().toTypedArray())
                                .toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    /**
     * **`null` 의 뜻이 라벨 지정과 다르다.** 저쪽 `null` 은 「참석자 중에 없다」로 사람이
     * 확정한 값이지만, 여기서는 「이 발화는 다시 라벨의 지정을 따른다」는 해제다.
     */
    @Test
    @WithMockMember
    fun `개별 지정을 해제하면 다시 라벨을 따른다`() {
        every {
            assignSegmentSpeakerService(
                userId = DocsFixtures.MEMBER_ID,
                noteId = DocsFixtures.NOTE_ID,
                segmentId = DocsFixtures.SEGMENT_ID,
                targetParticipantId = null,
            )
        } returns SegmentSpeaker(DocsFixtures.SEGMENT_ID, null)

        assignSegment("""{"participantId":null}""")
            .andExpect(status().isOk)
            // `doesNotExist()` 를 쓰면 Spring 이 `null` 을 「없음」으로 쳐서 계약과 반대인
            // 단언이 통과한다. 실제 payload 에는 키가 있고 값이 null 이다.
            .andExpect(jsonPath("$.data.assignedParticipantId").isEmpty)
    }

    @Test
    @WithMockMember
    fun `이 회의의 발화가 아니면 찾을 수 없다`() {
        every {
            assignSegmentSpeakerService(any(), any(), any(), any())
        } throws TranscriptSegmentNotFoundException()

        assignSegment("""{"participantId":"${DocsFixtures.PARTICIPANT_ID}"}""")
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("TRANSCRIPT_SEGMENT_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "assignSegmentSpeaker_TranscriptSegmentNotFoundException",
                    resourceDetails = segmentResource("AppErrorResponse"),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )
    }

    /**
     * 화면은 라벨이 붙은 줄에만 이 메뉴를 띄운다. 라벨 없는 줄에 지정을 저장하면
     * **화면에서 다시 지울 방법이 없는 행**이 남는다.
     */
    @Test
    @WithMockMember
    fun `화자가 나뉘지 않은 발화에는 붙일 수 없다`() {
        every { assignSegmentSpeakerService(any(), any(), any(), any()) } throws SegmentNotDiarizedException()

        assignSegment("""{"participantId":"${DocsFixtures.PARTICIPANT_ID}"}""")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("SEGMENT_NOT_DIARIZED"))
            .andDo(
                document(
                    identifier = "assignSegmentSpeaker_SegmentNotDiarizedException",
                    resourceDetails = segmentResource("AppErrorResponse"),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )
    }

    private fun assign(body: String): ResultActions = mockMvc.perform(
        put("/v1/notes/{noteId}/speakers/{label}", DocsFixtures.NOTE_ID, LABEL)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body),
    )

    /** 403 과 가르는 이유는 **사용자가 할 일이 다르기 때문**이다. */
    @Test
    @WithMockMember
    fun `이 회의의 참석자가 아닌 사람은 발화에 붙일 수 없다`() {
        every { assignSegmentSpeakerService(any(), any(), any(), any()) } throws ParticipantNotInNoteException()

        assignSegment("""{"participantId":"${DocsFixtures.GUEST_PARTICIPANT_ID}"}""")
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.error.code").value("PARTICIPANT_NOT_IN_NOTE"))
            .andDo(
                document(
                    identifier = "assignSegmentSpeaker_ParticipantNotInNoteException",
                    resourceDetails = segmentResource("AppErrorResponse"),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )
    }

    private fun assignSegment(body: String): ResultActions = mockMvc.perform(
        put(
            "/v1/notes/{noteId}/segments/{segmentId}/speaker",
            DocsFixtures.NOTE_ID,
            DocsFixtures.SEGMENT_ID,
        )
            .contentType(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun segmentResource(schema: String) = resourceDetails()
        .tag("Transcription")
        .summary("발화 하나에만 참석자를 연결하거나 개별 지정을 해제")
        .description(
            "라벨은 맞는데 그 줄 하나만 남의 말로 붙은 경우를 고친다. " +
                "라벨 전체를 옮기는 PUT /v1/notes/{noteId}/speakers/{label} 과 짝이고, 권한도 대상 규칙도 같다. " +
                "대상이 없으면 개별 지정을 해제한다 - 그 발화는 다시 라벨의 지정을 따른다. " +
                "라벨 지정의 null(「참석자 중에 없다」)과 뜻이 다르다. " +
                "응답은 그 발화 한 줄이다 - 딸려 바뀌는 화자가 없다.",
        )
        .requestSchema(Schema("AssignSegmentSpeakerRequest"))
        .responseSchema(Schema(schema))

    private fun segmentIdParameter() = tsidParameter("segmentId", "발화의 13자리 TSID", DocsFixtures.SEGMENT_ID)

    private fun segmentTargetFields(): List<FieldDescriptor> = listOf(
        tsidField(
            "participantId",
            "이 발화에 붙일 참여 기록의 13자리 TSID. userId 와 함께 보낼 수 없다. " +
                "셋 다 없으면 개별 지정을 해제한다 - 그 발화는 다시 화자 라벨의 지정을 따른다",
            DocsFixtures.PARTICIPANT_ID,
            optional = true,
            nullable = true,
        ),
        tsidField(
            "userId",
            "이 발화에 붙일 계정의 userId. 라벨 지정과 같은 규칙이다 - " +
                "**이 회의의 참여자가 아니면 참여자로 넣고 연결한다**",
            DocsFixtures.MEMBER_ID,
            optional = true,
            nullable = true,
        ),
        tsidField(
            "guestId",
            "연결할 임시 참여자의 guestId. 계정 없는 사람은 userId 가 없어 이것으로 가리킨다. " +
                "**이 회의의 참여자가 아니면 참여자로 넣고 연결한다** - 화자 후보가 이 회의 밖의 임시 참여자까지 닿는다",
            DocsFixtures.GUEST_ID,
            optional = true,
            nullable = true,
        ),
    )

    private fun segmentSpeakerFields(): List<FieldDescriptor> = listOf(
        tsidField("data.segmentId", "지정한 발화의 13자리 TSID", DocsFixtures.SEGMENT_ID),
        tsidField(
            "data.assignedParticipantId",
            "이 발화에만 붙은 참여 기록. null 이면 개별 지정이 없다 - 그 발화는 화자 라벨의 지정을 따른다",
            DocsFixtures.PARTICIPANT_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
    )

    private fun speakerResource(schema: String) = resourceDetails()
        .tag("Transcription")
        .summary("화자에 참석자를 연결하거나 「참석자 아님」으로 확정")
        .description(
            "화자 연결은 노트의 속성이 아니라 화자 라벨의 속성이다. " +
                "**노트에 닿는 워크스페이스 멤버면 누구나 고친다** - 회의록을 정리하는 사람이 그 회의에 안 들어간 경우가 흔하다. " +
                "대상을 가리키는 열쇠가 셋이고 뜻이 다르다 - participantId 는 이 회의의 참여 기록(임시 참여자와 나간 사람 포함), " +
                "userId 와 guestId 는 각각 계정과 임시 참여자이고 **참여자가 아니면 참여자로 넣는다**. " +
                "둘 이상을 함께 보내면 거절한다. 응답은 갱신된 화자 목록 전체다. " +
                "이 화자에 달린 발화 단위 지정은 함께 지워진다 - 「모든 발화에 적용」이 말 그대로가 되도록.",
        )
        // 요청 스키마에 이름을 준다. 안 주면 생성기가 경로 해시로 이름을 지어
        // (`v1-notes-noteId-speakers-label-647408416`) 계약을 읽는 쪽이 그 이름으로 타입을 만든다.
        .requestSchema(Schema("AssignSpeakerRequest"))
        .responseSchema(Schema(schema))

    private fun noteIdParameter() = tsidParameter("noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID)

    private fun labelParameter() = parameterWithName("label")
        .description("정규화된 화자 라벨")
        .docsParameter(example = LABEL, pattern = "^[A-Z0-9]{1,8}$")

    /**
     * **요청은 `contractRequired` 를 안 붙인다.** 응답은 서버가 두 키를 늘 내보내므로 계약이
     * required 지만, 요청은 **셋 중 하나만 보내는 것이 정상**이다 — 둘 다 없으면 「참석자 중에
     * 없다」다. required 로 못 박으면 계약이 그 요청을 거짓으로 만든다.
     */
    private fun targetFields(prefix: String = ""): List<FieldDescriptor> = listOf(
        tsidField(
            "${prefix}participantId",
            "연결할 참여 기록의 13자리 TSID. userId 와 함께 보낼 수 없다. " +
                "셋 다 없으면 「모르겠다」가 아니라 「참석자 중에 없다」로 확정한 것이다",
            DocsFixtures.PARTICIPANT_ID,
            optional = true,
            nullable = true,
        ),
        tsidField(
            "${prefix}userId",
            "연결할 계정의 userId. participantId 와 함께 보낼 수 없다. " +
                "**이 회의의 참여자가 아니면 참여자로 넣고 연결한다** - 화자 후보가 워크스페이스 멤버 전원이라 " +
                "아직 참여 기록이 없는 사람을 고를 수 있다. 계정 없는 임시 참여자는 이 값으로 가리킬 수 없다",
            DocsFixtures.MEMBER_ID,
            optional = true,
            nullable = true,
        ),
        tsidField(
            "${prefix}guestId",
            "연결할 임시 참여자의 guestId. 계정 없는 사람은 userId 가 없어 이것으로 가리킨다. " +
                "**이 회의의 참여자가 아니면 참여자로 넣고 연결한다** - 화자 후보가 이 회의 밖의 임시 참여자까지 닿는다",
            DocsFixtures.GUEST_ID,
            optional = true,
            nullable = true,
        ),
    )

    private fun speakerFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("data.speakers")
            .description("갱신된 화자 목록 **전체**. 한 사람이 여러 화자를 맡을 수 있다 - 새로 붙여도 다른 화자에서 안 떨어진다")
            .docsField(JsonFieldType.ARRAY),
        fieldWithPath("data.speakers[].label")
            .description("정규화된 화자 라벨")
            .docsField(JsonFieldType.STRING, example = LABEL),
        fieldWithPath("data.speakers[].speakingMs")
            .description("이 화자의 turn 길이 합")
            .docsField(JsonFieldType.NUMBER, example = 940000, format = "int64", minimum = 0),
        fieldWithPath("data.speakers[].segmentCount")
            .description("이 화자가 붙은 발화 수")
            .docsField(JsonFieldType.NUMBER, example = 128, format = "int32", minimum = 0),
        tsidField(
            "data.speakers[].representativeSegmentId",
            "가장 긴 발화. 목소리를 기억 못 해도 말투로 짚을 수 있다",
            DocsFixtures.SEGMENT_ID,
        ),
        tsidField(
            "data.speakers[].assignedParticipantId",
            "연결된 참여 기록. 계정 여부와 상관없이 붙은 사람을 가리킨다. null + confirmed 는 「참석자 중에 없다」",
            DocsFixtures.PARTICIPANT_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        fieldWithPath("data.speakers[].assignedName")
            .description("연결된 사람의 이름. 계정 이름이거나 임시 참여자 이름이다")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                example = DocsFixtures.MEMBER_NAME,
            ),
        fieldWithPath("data.speakers[].confirmed")
            .description("사람이 답했나. null + confirmed 는 「참석자 중에 없다」로 확정한 것이다")
            .docsField(JsonFieldType.BOOLEAN, example = true),
    )

    private fun diarization(assigned: Boolean = true, guest: Boolean = false) = NoteTranscript.Diarization(
        NoteTranscript.Diarization.Status.MAPPED,
        listOf(
            NoteTranscript.Diarization.Speaker(
                label = LABEL,
                speakingMs = 940_000,
                segmentCount = 128,
                representativeSegmentId = DocsFixtures.SEGMENT_ID,
                assignedParticipantId = when {
                    !assigned -> null
                    guest -> DocsFixtures.GUEST_PARTICIPANT_ID
                    else -> DocsFixtures.PARTICIPANT_ID
                },
                assignedName = when {
                    !assigned -> null
                    guest -> DocsFixtures.GUEST_NAME
                    else -> DocsFixtures.MEMBER_NAME
                },
                confirmed = true,
            ),
        ),
    )

    private companion object {
        const val LABEL = "A"
    }
}
