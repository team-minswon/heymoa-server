package com.heymoa.note.presentation.api

import com.heymoa.note.application.dto.NoteAgendasResult
import com.heymoa.note.domain.Agenda
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath

/** 안건 목록 응답의 문서 필드와 예시. 공개 GET 과 내부 GET·PUT 이 같은 응답 모양을 쓴다. */
internal object NoteAgendaDocs {
    const val AGENDA_ID = DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID
    const val PROPOSAL_ID = "0K9GVJT2C4Q2A"

    val result = NoteAgendasResult(
        asOfSequence = 42,
        agendas = listOf(
            Agenda(
                id = AGENDA_ID,
                noteId = DocsFixtures.NOTE_ID,
                title = "배포 일정",
                completed = false,
                proposalIds = listOf(PROPOSAL_ID),
                conclusions = listOf(Agenda.Sentence("다음 주 화요일에 배포한다", listOf(PROPOSAL_ID))),
            ),
        ),
    )

    fun responseFields(prefix: String = "data"): List<FieldDescriptor> = listOf(
        fieldWithPath("$prefix.asOfSequence").optional()
            .description("이 목록이 반영한 마지막 발화 sequence. 아직 확정이 없으면 null")
            .docsField(JsonFieldType.NUMBER, nullable = true, example = 42),
        fieldWithPath("$prefix.agendas").description("처음 생긴 순서의 안건. 새 안건은 끝에 붙는다")
            .docsField(JsonFieldType.ARRAY),
        tsidField("$prefix.agendas[].agendaId", "안건의 13자리 TSID", AGENDA_ID),
        fieldWithPath("$prefix.agendas[].title").description("안건 제목")
            .docsField(JsonFieldType.STRING, example = "배포 일정", minLength = 1),
        fieldWithPath("$prefix.agendas[].completed").description("완료 여부. 다음 확정에서 다시 열릴 수 있다")
            .docsField(JsonFieldType.BOOLEAN, example = false),
        fieldWithPath("$prefix.agendas[].proposalIds").description("소속 명제 id. 철회된 명제는 빠진다")
            .docsField(JsonFieldType.ARRAY),
        *sentenceFields("$prefix.agendas[].description", "회의 뒤 요약의 설명 문장. 회의 중에는 빈 배열"),
        *sentenceFields("$prefix.agendas[].conclusions", "회의 뒤 요약의 결론 문장. 회의 중에는 빈 배열"),
        *sentenceFields("$prefix.agendas[].openItems", "회의 뒤 요약의 열린 항목 문장. 회의 중에는 빈 배열"),
    )

    private fun sentenceFields(path: String, description: String): Array<FieldDescriptor> = arrayOf(
        fieldWithPath(path).description(description).docsField(JsonFieldType.ARRAY),
        fieldWithPath("$path[].text").optional().description("문장")
            .docsField(JsonFieldType.STRING, contractRequired = true, example = "다음 주 화요일에 배포한다"),
        fieldWithPath("$path[].proposalIds").optional().description("문장의 근거 명제 id. 그 안건의 소속 안에서만 나온다")
            .docsField(JsonFieldType.ARRAY, contractRequired = true),
    )
}
