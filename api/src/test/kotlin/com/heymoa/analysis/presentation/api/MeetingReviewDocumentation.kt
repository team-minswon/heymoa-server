package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.assigneeFields
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.dueField
import com.heymoa.support.docs.tsidField
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath

internal object MeetingReviewDocumentation {
    fun response() = AppResponseDocumentation.successResponseFields(*fields("data").toTypedArray())

    /** 검토본 응답의 필드. 에이전트 쓰기 응답처럼 다른 자리에 실릴 때 [prefix] 를 바꿉니다. */
    fun fields(prefix: String) = listOf(
        tsidField("$prefix.noteId", "회의 식별자", DocsFixtures.NOTE_ID),
        tsidField("$prefix.reviewId", "별도 검토본 식별자", DocsFixtures.ANALYSIS_ID),
        number("$prefix.reviewVersion", "검토본 CAS 버전"),
        fieldWithPath("$prefix.items").description("저장된 검토 항목. 제외 항목도 포함합니다").type(JsonFieldType.ARRAY),
        tsidField("$prefix.items[].itemId", "서버 발급 검토 항목 ID", DocsFixtures.MEETING_ITEM_ID),
        number("$prefix.items[].revision", "항목 CAS 버전"),
        fieldWithPath("$prefix.items[].kind").description("항목 종류")
            .docsField(JsonFieldType.STRING, enumValues = ProposalKind.entries.map { it.name }),
        fieldWithPath("$prefix.items[].content").description("검토한 내용").docsField(JsonFieldType.STRING, minLength = 1),
        fieldWithPath("$prefix.items[].included").description("검토 대상 포함 여부").type(JsonFieldType.BOOLEAN),
        fieldWithPath(
            "$prefix.items[].projectSelected",
        ).description("결정·할 일의 프로젝트 반영 선택. 기본 false이며 검토 완료 때 승인됩니다").type(JsonFieldType.BOOLEAN),
        fieldWithPath("$prefix.items[].edited").description("사람이 수정한 항목 여부").type(JsonFieldType.BOOLEAN),
        *assigneeFields(
            "$prefix.items[].assignee",
            "담당. 할 일·이슈·질문 항목만 가집니다. 회의 라벨은 조회 시점 화자 지정으로 풉니다. 없으면 null",
        ),
        dueField("$prefix.items[].due", "기한 날짜. 할 일·이슈·질문 항목만 가집니다. 없으면 null"),
        tsidField(
            "$prefix.items[].authoredByUserId",
            "사람 추가 항목의 작성자. 원본 복사 항목은 null",
            DocsFixtures.MEMBER_ID,
            nullable = true,
            optional = true,
            contractRequired = true,
        ),
        fieldWithPath("$prefix.items[].citations").description("이 항목에 저장된 전사 참조")
            .type(JsonFieldType.ARRAY),
        tsidField("$prefix.items[].citations[].segmentId", "같은 회의의 전사 ID", DocsFixtures.SEGMENT_ID),
        fieldWithPath("$prefix.items[].citations[].role").description("저장된 인용 역할")
            .docsField(JsonFieldType.STRING, enumValues = CitationRole.entries.map { it.name }),
        fieldWithPath("$prefix.items[].originalProposalRef").description("원본 명제 출처. 사람 추가는 null")
            .docsField(JsonFieldType.OBJECT, nullable = true),
        tsidField(
            "$prefix.items[].originalProposalRef.proposalId",
            "원본 명제 ID",
            DocsFixtures.SESSION_ID,
            optional = true,
            contractRequired = true,
        ),
        fieldWithPath("$prefix.items[].originalProposalRef.revision").description("원본 명제 판")
            .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, optional = true, contractRequired = true),
        fieldWithPath("$prefix.items[].replacements")
            .description("최신 분석이 제안한 대체(끝낼 옛 노드). 끝내려면 decisions 로 END 를 저장하고, 확정은 포함 항목의 END 대상만 끝냅니다")
            .type(JsonFieldType.ARRAY),
        fieldWithPath("$prefix.items[].replacements[].target").description("끝내자고 제안한 이 프로젝트의 지식 노드와 그 출처")
            .type(JsonFieldType.OBJECT),
        tsidField("$prefix.items[].replacements[].target.itemId", "지식 노드 ID", DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID),
        number("$prefix.items[].replacements[].target.revision", "지식 노드 판"),
        fieldWithPath("$prefix.items[].replacements[].target.kind").description("지식 노드 종류. 할 일은 노드가 아니라 없습니다")
            .docsField(
                JsonFieldType.STRING,
                enumValues = ProposalKind.entries.filter { it != ProposalKind.ACTION_ITEM }.map { it.name },
            ),
        text("$prefix.items[].replacements[].target.content", "지식 노드 내용"),
        tsidField(
            "$prefix.items[].replacements[].target.noteId",
            "그 노드를 확정한 회의. 삭제하면 null",
            DocsFixtures.NOTE_ID,
            optional = true,
            nullable = true,
        ),
        fieldWithPath("$prefix.items[].replacements[].target.noteTitle").description("그 회의의 제목. 삭제하면 null")
            .docsField(JsonFieldType.STRING, optional = true, nullable = true, contractRequired = true),
        fieldWithPath("$prefix.items[].replacements[].target.approvedAt").description("그 노드를 확정한 시각")
            .docsField(JsonFieldType.STRING, format = "date-time"),
        fieldWithPath("$prefix.items[].replacements[].target.endedAt")
            .description("이 노드가 끝났으면 그 시각. 확정 전에는 다른 확정이 끝낸 것이고, 확정 뒤 조회면 이 확정이 끝낸 것도 포함합니다. 현재 노드면 null")
            .docsField(
                JsonFieldType.STRING,
                format = "date-time",
                optional = true,
                nullable = true,
                contractRequired = true,
            ),
        *targetOriginalProposal("$prefix.items[].replacements[].target", "이 노드가 된 검토 항목의 원래 명제. 사람이 더한 항목이면 null"),
        text("$prefix.items[].replacements[].kind", "AI 관계 종류. 서버는 해석하지 않습니다"),
        text("$prefix.items[].replacements[].label", "관계 이름"),
        text("$prefix.items[].replacements[].reason", "제안 이유"),
        decision(
            "$prefix.items[].replacements[].decision",
            "사람이 저장한 선택. 끝내기 END·유지 KEEP, 안 골랐으면 null",
            listOf(MeetingSuggestionDecision.END, MeetingSuggestionDecision.KEEP),
        ),
        fieldWithPath("$prefix.items[].taskChanges")
            .description("최신 분석이 제안한 기존 할 일 변경. APPLY 선택과 초안을 저장하면 검토 완료 때 서버가 일괄 적용합니다")
            .type(JsonFieldType.ARRAY),
        fieldWithPath("$prefix.items[].taskChanges[].target").description("바꾸자고 제안한 이 프로젝트의 할 일")
            .type(JsonFieldType.OBJECT),
        tsidField("$prefix.items[].taskChanges[].target.itemId", "할 일 ID", DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID),
        number("$prefix.items[].taskChanges[].target.revision", "할 일 판"),
        *targetOriginalProposal(
            "$prefix.items[].taskChanges[].target",
            "이 할 일을 만든 검토 항목의 원래 명제. 사람이 더한 항목이나 공개 경로로 만든 할 일이면 null",
        ),
        fieldWithPath("$prefix.items[].taskChanges[].status").description("바꿀 상태. null 이면 그대로")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                enumValues = KnowledgeTaskStatus.entries.map { it.name },
            ),
        fieldWithPath("$prefix.items[].taskChanges[].assignee").description("담당 변경. null 이면 담당은 그대로")
            .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = true),
        *assigneeFields("$prefix.items[].taskChanges[].assignee.value", "바꿀 담당. null 이면 해제"),
        fieldWithPath("$prefix.items[].taskChanges[].due").description("기한 변경. null 이면 기한은 그대로")
            .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = true),
        dueField("$prefix.items[].taskChanges[].due.value", "바꿀 기한. null 이면 해제"),
        text("$prefix.items[].taskChanges[].reason", "제안 이유"),
        decision(
            "$prefix.items[].taskChanges[].decision",
            "APPLY는 확정 때 반영, KEEP은 미반영, APPLIED는 이미 적용한 옛 이력으로 재적용하지 않습니다. 미선택은 null입니다",
            listOf(MeetingSuggestionDecision.APPLY, MeetingSuggestionDecision.APPLIED, MeetingSuggestionDecision.KEEP),
        ),
        *taskChangeFields("$prefix.items[].taskChanges[].draft", request = false),
        fieldWithPath("$prefix.items[].suggestedAssignment")
            .description("화자 분리 뒤 판정한 이 할 일의 담당 · 기한 제안. 받으려면 항목 수정으로 반영합니다. 제안이 없으면 null")
            .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = true),
        fieldWithPath("$prefix.items[].decisions")
            .description("사람이 저장한 선택. 현재 제안에서 사라진 대상도 포함하므로 재조회 뒤 null PATCH로 해제할 수 있습니다")
            .type(JsonFieldType.ARRAY),
        tsidField(
            "$prefix.items[].decisions[].targetId",
            "저장된 선택의 대상 노드 또는 할 일 ID",
            DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID,
            optional = true,
            contractRequired = true,
        ),
        fieldWithPath("$prefix.items[].decisions[].decision")
            .description("저장된 선택. APPLIED는 이미 적용한 이력이며 변경하거나 다시 적용하지 않습니다")
            .docsField(
                JsonFieldType.STRING,
                enumValues = MeetingSuggestionDecision.entries.map { it.name },
                optional = true,
                contractRequired = true,
            ),
        *taskChangeFields("$prefix.items[].decisions[].taskChange", request = false),
        *assigneeFields("$prefix.items[].suggestedAssignment.assignee", "제안한 담당. 없거나 풀 수 없으면 null"),
        dueField("$prefix.items[].suggestedAssignment.due", "제안한 기한. 없으면 null"),
    )

    fun add() = listOf(
        number("expectedReviewVersion", "읽은 검토본 버전"),
        fieldWithPath("kind").description("추가할 항목 종류")
            .docsField(JsonFieldType.STRING, enumValues = ProposalKind.entries.map { it.name }),
        text("content", "사람이 작성한 내용"),
        *assigneeFields(
            "assignee",
            "담당. 할 일·이슈·질문만 받고 그 밖의 kind 에 주면 400 입니다. " +
                "사람은 {type: USER|GUEST, id}, 회의 라벨은 {type: SPEAKER_LABEL, label}",
            request = true,
            keys = listOf("id", "label"),
        ),
        dueField("due", "기한 날짜. 할 일·이슈·질문만 받고 그 밖의 kind 에 주면 400 입니다", request = true),
        fieldWithPath("topicOrdinal")
            .description(
                "주제 안에서 추가하는 항목의 요약 주제 번호. 주면 그 주제의 요약 members 에 합쳐지고, " +
                    "최신 요약에 없는 번호이거나 요약이 성공하지 않았으면 400 입니다. 생략하면 주제에 속하지 않습니다",
            )
            .docsField(JsonFieldType.NUMBER, optional = true, format = "int32"),
        fieldWithPath("citations").description("선택한 같은 회의 전사. 생략 시 빈 목록")
            .docsField(JsonFieldType.ARRAY, optional = true),
        tsidField(
            "citations[].segmentId",
            "같은 회의 전사 ID",
            DocsFixtures.SEGMENT_ID,
            optional = true,
            contractRequired = true,
        ),
        fieldWithPath("citations[].role").description("인용 역할")
            .docsField(
                JsonFieldType.STRING,
                enumValues = CitationRole.entries.map { it.name },
                optional = true,
                contractRequired = true,
            ),
    )

    fun update() = listOf(
        number("expectedReviewVersion", "읽은 검토본 버전"),
        number("expectedItemRevision", "읽은 항목 버전"),
        text("content", "생략 시 유지. null과 빈 내용은 거절합니다", optional = true),
        fieldWithPath("included").description("포함/제외. 생략 시 유지, null은 거절합니다")
            .docsField(JsonFieldType.BOOLEAN, optional = true),
        fieldWithPath("projectSelected").description("결정·할 일의 프로젝트 반영 선택. 생략 시 유지, null은 거절합니다")
            .docsField(JsonFieldType.BOOLEAN, optional = true),
        *assigneeFields(
            "assignee",
            "생략 시 유지, null은 해제. 모양과 받는 kind 는 추가와 같습니다",
            request = true,
            keys = listOf("id", "label"),
        ),
        dueField("due", "생략 시 유지, null은 해제", request = true),
        fieldWithPath("decisions").description("분석 제안에 대한 선택. 생략 시 모두 유지하고 준 대상만 바꿉니다. null은 거절합니다")
            .docsField(JsonFieldType.ARRAY, optional = true),
        tsidField(
            "decisions[].targetId",
            "대체 제안은 대상 노드 ID, 기존 할 일 변경 제안은 대상 할 일 ID. 같은 대상을 두 번 줄 수 없습니다",
            DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID,
            optional = true,
            contractRequired = true,
        ),
        fieldWithPath("decisions[].decision")
            .description("대체는 END·KEEP, 업무 변경은 APPLY·KEEP. APPLIED는 옛 즉시 반영 이력으로 선택 변경이 불가합니다. null은 선택·초안을 지웁니다")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                enumValues = MeetingSuggestionDecision.entries.map { it.name },
            ),
        *taskChangeFields("decisions[].taskChange", request = true),
    )

    private fun taskChangeFields(path: String, request: Boolean) = arrayOf(
        fieldWithPath(path).description(
            if (request) {
                "APPLY에는 필수인 업무 변경 초안. KEEP에서 생략하면 저장된 초안을 유지하며 객체를 주면 전체 교체합니다"
            } else {
                "사람이 저장한 업무 변경 초안. 없으면 null이며 원본 제안과 별도로 보존합니다"
            },
        ).docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = !request),
        fieldWithPath("$path.expectedRevision").description("제안 target.revision과 같은 기대 업무 판. 승인에서 달라졌으면 전체 409입니다")
            .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, optional = true, contractRequired = true),
        fieldWithPath("$path.status").description("바꿀 상태. null 또는 생략은 미변경입니다")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = !request,
                enumValues = KnowledgeTaskStatus.entries.map { it.name },
            ),
        fieldWithPath("$path.assignee").description("null 또는 생략은 담당 미변경입니다")
            .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = !request),
        fieldWithPath("$path.assignee.value").description("담당 참조 원문. null이면 해제하며 객체 안 value 키는 필수입니다")
            .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = true),
        fieldWithPath("$path.assignee.value.type").description("USER·GUEST는 id, SPEAKER_LABEL은 label을 사용합니다")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                enumValues = listOf("USER", "GUEST", "SPEAKER_LABEL"),
            ),
        tsidField(
            "$path.assignee.value.id",
            "사람 담당 ID. 회의 라벨이면 null 또는 생략입니다",
            DocsFixtures.MEMBER_ID,
            optional = true,
            nullable = !request,
        ),
        fieldWithPath("$path.assignee.value.label").description("회의 라벨. 사람 담당이면 null 또는 생략입니다")
            .docsField(JsonFieldType.STRING, optional = true, nullable = !request, maxLength = 8),
        fieldWithPath("$path.due").description("null 또는 생략은 기한 미변경입니다")
            .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = !request),
        fieldWithPath("$path.due.value").description("바꿀 날짜. null이면 해제하며 객체 안 value 키는 필수입니다")
            .docsField(
                JsonFieldType.STRING,
                format = "date",
                optional = true,
                nullable = true,
                contractRequired = true,
            ),
    )

    private fun decision(path: String, description: String, values: List<MeetingSuggestionDecision>) =
        fieldWithPath(path).description(description)
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                enumValues = values.map { it.name },
            )

    private fun number(path: String, description: String) = fieldWithPath(path).description(description)
        .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1)

    private fun text(path: String, description: String, optional: Boolean = false, nullable: Boolean = false) =
        fieldWithPath(path).description(description)
            .docsField(
                JsonFieldType.STRING,
                optional = optional || nullable,
                nullable = nullable,
                contractRequired = nullable && !optional,
                minLength = 1,
            )

    /** 카드 대상의 원래 명제. 웹이 회의 간 연결(명제 기준)과 같은 지난 항목을 가리키는지 맞춰 보는 데 씁니다. */
    private fun targetOriginalProposal(path: String, description: String) = arrayOf(
        fieldWithPath("$path.originalProposalRef").description(description)
            .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = true),
        tsidField("$path.originalProposalRef.proposalId", "원래 명제 ID", DocsFixtures.SESSION_ID, optional = true),
        fieldWithPath("$path.originalProposalRef.revision").description("원래 명제 판")
            .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, optional = true, contractRequired = true),
    )
}
