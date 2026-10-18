package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import java.time.Instant

/** 회의 간 연결 응답의 문서 필드와 예시. 공개·내부 경로가 같은 모양을 쓴다. */
internal object ProjectMeetingLinkDocs {
    private const val EARLIER = "0K9GVJT2C4N01"
    private const val LATER = DocsFixtures.NOTE_ID
    private const val AGENDA = "0K9GVJT2C4A01"

    val result = ProjectMeetingLinks(
        listOf(
            ProjectMeetingLinks.Note(LATER, "주간 회의", Instant.parse("2026-10-08T01:00:00Z"), emptyList()),
            ProjectMeetingLinks.Note(
                EARLIER,
                "배포 회의",
                Instant.parse("2026-10-01T01:00:00Z"),
                listOf(ProjectMeetingLinks.Agenda(AGENDA, "배포 일정", true, listOf("0K9GVJT2C4P01"))),
            ),
        ),
        listOf(
            ProjectMeetingLinks.MeetingLink(
                "SUPERSEDES",
                "배포 요일이 바뀌었다",
                listOf(12),
                ProjectMeetingLinks.Endpoint(LATER, "0K9GVJT2C4P02", 1, ProposalKind.DECISION, "목요일로 바꾼다"),
                ProjectMeetingLinks.Endpoint(EARLIER, "0K9GVJT2C4P01", 2, ProposalKind.DECISION, "화요일에 배포한다"),
            ),
            ProjectMeetingLinks.MeetingLink(
                "SUCCEEDS",
                "승인된 작업을 이어 확인합니다",
                listOf(14),
                ProjectMeetingLinks.Endpoint(LATER, "0K9GVJT2C4P03", 1, ProposalKind.DECISION, "작업을 다시 검토한다"),
                ProjectMeetingLinks.Endpoint(
                    null,
                    null,
                    1,
                    ProposalKind.ACTION_ITEM,
                    "기존 작업",
                    "APPROVED",
                    "0K9GVJT2C4T01",
                ),
            ),
        ),
        listOf(
            ProjectMeetingLinks.AgendaLink(
                ProjectMeetingLinks.AgendaEnd(LATER, "0K9GVJT2C4A02"),
                ProjectMeetingLinks.AgendaEnd(EARLIER, AGENDA),
            ),
        ),
        conflicts = listOf(
            ProjectMeetingLinks.MeetingLink(
                "CANCELS",
                "기존 작업을 하지 않기로 정했습니다",
                listOf(13),
                ProjectMeetingLinks.Endpoint(LATER, "0K9GVJT2C4P03", 1, ProposalKind.DECISION, "작업을 중단한다"),
                ProjectMeetingLinks.Endpoint(
                    null,
                    null,
                    1,
                    ProposalKind.ACTION_ITEM,
                    "기존 작업",
                    "APPROVED",
                    "0K9GVJT2C4T01",
                ),
            ),
        ),
    )

    const val DESCRIPTION =
        "프로젝트의 끝난 노트 최근 N 개(서버 설정)와 그 사이의 회의 간 연결이다. 연결은 각 노트의 가장 최근 회의 뒤 분석이 " +
            "냈고, 양 끝이 이 노트들 안에 있는 것만 나간다. noteId 를 주면 그 노트가 출발이나 도착인 연결과 양 끝 노트만 낸다. " +
            "연결은 화면 표시용이고 지난 항목의 상태를 바꾸지 않는다."

    fun resource(summary: String, responseSchema: String) = resourceDetails()
        .tag("Projects")
        .summary(summary)
        .description(DESCRIPTION)
        .responseSchema(Schema(responseSchema))

    fun noteIdQuery(): ParameterDescriptor = parameterWithName("noteId").optional()
        .description("이 노트 둘레만 볼 때 주는 노트 id")

    fun response(): Array<FieldDescriptor> = AppResponseDocumentation.successResponseFields(
        fieldWithPath("data.notes").description("끝난 노트. 최근 순").docsField(JsonFieldType.ARRAY),
        tsidField("data.notes[].noteId", "노트 id", LATER),
        fieldWithPath("data.notes[].title").description("노트 제목").docsField(JsonFieldType.STRING, minLength = 1),
        instantField("data.notes[].startedAt", "회의 시작 시각. 노트 목록과 같은 기준"),
        fieldWithPath("data.notes[].agendas").description("그 노트의 안건").docsField(JsonFieldType.ARRAY),
        tsidField("data.notes[].agendas[].agendaId", "안건 id", AGENDA),
        fieldWithPath("data.notes[].agendas[].title").description("안건 제목").docsField(JsonFieldType.STRING),
        fieldWithPath("data.notes[].agendas[].completed").description("완료 여부").docsField(JsonFieldType.BOOLEAN),
        fieldWithPath("data.notes[].agendas[].proposalIds").description("소속 명제 id. 철회된 명제는 빠진다")
            .docsField(JsonFieldType.ARRAY),
        fieldWithPath("data.meetingLinks").description("명제의 이어짐. 새 결과는 SUCCEEDS이며 옛 결과의 관계 종류도 보존합니다")
            .docsField(JsonFieldType.ARRAY),
        fieldWithPath("data.meetingLinks[].kind").description("관계 종류. 서버는 해석하지 않는다(ai 계약이 정함)")
            .docsField(JsonFieldType.STRING, example = "SUPERSEDES"),
        fieldWithPath("data.meetingLinks[].reason").description("한 줄 이유").docsField(JsonFieldType.STRING),
        fieldWithPath("data.meetingLinks[].evidenceSequences").description("이번 쪽 근거 발화 sequence")
            .docsField(JsonFieldType.ARRAY),
        *endpoint("data.meetingLinks[].source", "출발(뒤 회의의 명제)"),
        *endpoint("data.meetingLinks[].target", "도착(같은 회의·이전 회의 명제 또는 승격 항목)"),
        fieldWithPath("data.conflicts").description("충돌·대체·취소·해결. 관계 제안만으로 상태를 바꾸지 않습니다")
            .docsField(JsonFieldType.ARRAY),
        fieldWithPath("data.conflicts[].kind").description("AI가 판정한 강한 관계 종류")
            .docsField(
                JsonFieldType.STRING,
                enumValues = listOf("CONFLICTS_WITH", "SUPERSEDES", "CANCELS", "RESOLVES"),
            ),
        fieldWithPath("data.conflicts[].reason").description("관계 판정 근거")
            .docsField(JsonFieldType.STRING),
        fieldWithPath("data.conflicts[].evidenceSequences").description("출발 회의의 근거 발화 순번")
            .docsField(JsonFieldType.ARRAY),
        *endpoint("data.conflicts[].source", "출발 명제"),
        *endpoint("data.conflicts[].target", "같은 회의·이전 회의 명제 또는 승격 항목"),
        fieldWithPath("data.agendaLinks").description("안건 이어짐").docsField(JsonFieldType.ARRAY),
        tsidField("data.agendaLinks[].source.noteId", "출발 회의 노트 id", LATER),
        tsidField("data.agendaLinks[].source.agendaId", "출발 안건 id", "0K9GVJT2C4A02"),
        tsidField("data.agendaLinks[].target.noteId", "같은 회의 또는 이전 회의 노트 id", EARLIER),
        tsidField("data.agendaLinks[].target.agendaId", "같은 회의의 앞 안건 또는 이전 회의 안건 id", AGENDA),
    ).toTypedArray()

    private fun endpoint(path: String, description: String, optional: Boolean = false): Array<FieldDescriptor> =
        arrayOf(
            fieldWithPath(path).description(description).docsField(JsonFieldType.OBJECT, optional = optional),
            tsidField(
                "$path.noteId",
                "노트 ID 또는 null",
                LATER,
                nullable = path.endsWith(".target"),
                optional = optional || path.endsWith(".target"),
            ),
            tsidField(
                "$path.proposalId",
                "명제 ID 또는 null",
                "0K9GVJT2C4P01",
                nullable = path.endsWith(".target"),
                optional = optional || path.endsWith(".target"),
            ),
            fieldWithPath("$path.revision").description("관계가 가리킨 판")
                .docsField(JsonFieldType.NUMBER, minimum = 1, optional = optional),
            fieldWithPath("$path.proposalKind").description("종류")
                .docsField(
                    JsonFieldType.STRING,
                    enumValues = ProposalKind.entries.map { it.name },
                    optional = optional,
                ),
            fieldWithPath("$path.content").description("대상 내용").docsField(JsonFieldType.STRING, optional = optional),
            fieldWithPath("$path.type").description("승격 대상 구분")
                .docsField(
                    JsonFieldType.STRING,
                    nullable = true,
                    optional = true,
                    enumValues = listOf("APPROVED"),
                ),
            tsidField("$path.itemId", "승격 ID", AGENDA, nullable = true, optional = true),
        )
}
