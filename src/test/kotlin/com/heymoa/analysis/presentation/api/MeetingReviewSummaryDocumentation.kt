package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath

internal object MeetingReviewSummaryDocumentation {
    private const val TOPIC = "data.topics[]"

    fun response() = AppResponseDocumentation.successResponseFields(
        tsidField("data.noteId", "회의 식별자", DocsFixtures.NOTE_ID),
        fieldWithPath("data.status")
            .description(
                "SUCCEEDED 는 SUMMARY 영역 성공, FAILED 는 SUMMARY 영역 실패입니다. NOT_AVAILABLE 은 분석 요청이 없거나 " +
                    "콜백 전이거나 요청에 SUMMARY 영역이 없는 경우입니다. FAILED 의 오류 코드는 싣지 않습니다",
            )
            .docsField(JsonFieldType.STRING, enumValues = MeetingReviewSummaryStatus.entries.map { it.name }),
        tsidField(
            "data.resultVersion",
            "AI 가 낸 SUMMARY 결과 판. SUCCEEDED 일 때만 있습니다",
            DocsFixtures.ANALYSIS_ID,
            nullable = true,
        ),
        fieldWithPath("data.headline").description("timeline 에 서는 한 줄. SUCCEEDED 이고 주제가 있을 때만 있습니다")
            .docsField(JsonFieldType.OBJECT, nullable = true),
        text("data.headline.text", "한 줄 요약"),
        ordinals("data.headline.topics", "이 줄이 말하는 주제의 ordinal"),
        fieldWithPath("data.lead").description("회의 전체를 말하는 한두 문장. SUCCEEDED 가 아니면 빈 배열")
            .type(JsonFieldType.ARRAY),
        text("data.lead[].text", "리드 문장"),
        ordinals("data.lead[].topics", "이 문장이 말하는 주제의 ordinal"),
        fieldWithPath("data.topics").description("주제 묶음과 그 서술. ordinal 오름차순. SUCCEEDED 가 아니면 빈 배열")
            .type(JsonFieldType.ARRAY),
        fieldWithPath("$TOPIC.ordinal").description("주제 순번")
            .docsField(JsonFieldType.NUMBER, format = "int32", minimum = 1),
        text("$TOPIC.title", "뿌리 안건이 있으면 그 안건 본문, 없으면 AI 가 쓴 한 줄"),
        tsidField(
            "$TOPIC.agendaItemId",
            "뿌리 안건 항목. 어느 안건에도 닿지 않는 묶음이면 null",
            DocsFixtures.MEETING_ITEM_ID,
            nullable = true,
        ),
        tsidField(
            "$TOPIC.centerItemId",
            "그래프에서 가운데 둘 항목. 관계 없는 묶음이면 null",
            DocsFixtures.MEETING_ITEM_ID,
            nullable = true,
        ),
        fieldWithPath(
            "$TOPIC.members",
        ).description("이 주제에 소속된 검토 항목. 분석이 묶은 항목 뒤에 사람이 이 주제에서 추가한 항목이 붙습니다").type(JsonFieldType.ARRAY),
        tsidField("$TOPIC.members[].itemId", "검토 항목 ID", DocsFixtures.MEETING_ITEM_ID),
        fieldWithPath("$TOPIC.members[].kind").description("항목 종류")
            .docsField(JsonFieldType.STRING, enumValues = ProposalKind.entries.map { it.name }),
        fieldWithPath("$TOPIC.members[].uncertain").description("UNCERTAIN 판정 관계로만 이 주제에 들어온 항목이면 true")
            .type(JsonFieldType.BOOLEAN),
        itemIds("$TOPIC.alsoItemIds", "이 주제의 안건에도 붙었지만 앞선 다른 주제에 소속된 항목"),
        fieldWithPath("$TOPIC.relations").description("이 주제 안의 관계. 관계 없는 묶음이면 빈 배열").type(JsonFieldType.ARRAY),
        *relationKey("$TOPIC.relations[]"),
        text("$TOPIC.relations[].label", "관계 이름"),
        text("$TOPIC.relations[].reason", "관계 이유"),
        fieldWithPath("$TOPIC.relations[].judgment").description("AI 판정")
            .docsField(JsonFieldType.STRING, enumValues = MeetingRelationJudgment.entries.map { it.name }),
        itemIds("$TOPIC.relations[].evidence", "이 관계의 근거 발화 ID", DocsFixtures.SEGMENT_ID),
        fieldWithPath("$TOPIC.sentences").description("주제 서술 문장").type(JsonFieldType.ARRAY),
        text("$TOPIC.sentences[].text", "문장"),
        itemIds("$TOPIC.sentences[].itemIds", "이 문장이 말하는 항목"),
        fieldWithPath("$TOPIC.sentences[].relations")
            .description("이 문장이 말하는 관계. 원소는 같은 주제 relations 의 키입니다")
            .type(JsonFieldType.ARRAY),
        *relationKey("$TOPIC.sentences[].relations[]"),
        fieldWithPath("$TOPIC.outline").description("주제의 골격. 관계로 채운 자리이고 서술이 아닙니다")
            .type(JsonFieldType.OBJECT),
        fieldWithPath("$TOPIC.outline.decisions").description("결정").type(JsonFieldType.ARRAY),
        tsidField("$TOPIC.outline.decisions[].itemId", "결정 항목", DocsFixtures.MEETING_ITEM_ID),
        itemIds("$TOPIC.outline.decisions[].insightItemIds", "이 결정을 뒷받침하는 인사이트"),
        fieldWithPath("$TOPIC.outline.actionItems").description("할 일").type(JsonFieldType.ARRAY),
        tsidField("$TOPIC.outline.actionItems[].itemId", "할 일 항목", DocsFixtures.MEETING_ITEM_ID),
        itemIds("$TOPIC.outline.actionItems[].progressItemIds", "이 할 일의 진행을 알린 현황"),
        fieldWithPath("$TOPIC.outline.issues").description("이슈").type(JsonFieldType.ARRAY),
        tsidField("$TOPIC.outline.issues[].itemId", "이슈 항목", DocsFixtures.MEETING_ITEM_ID),
        itemIds("$TOPIC.outline.issues[].backgroundItemIds", "이 이슈가 배경이 된 결정"),
        itemIds("$TOPIC.outline.issues[].resolvedByItemIds", "이 이슈를 해결하는 결정"),
        itemIds("$TOPIC.outline.observationItemIds", "어느 관계에도 붙지 않은 인사이트·현황"),
        itemIds("$TOPIC.openItemIds", "결론 없이 남은 질문·이슈 항목"),
        fieldWithPath("$TOPIC.signals").description("리드가 주제를 고르는 데 쓴 개수").type(JsonFieldType.OBJECT),
        count("$TOPIC.signals.itemCount", "소속 항목 수"),
        count("$TOPIC.signals.conclusionCount", "결정과 할 일의 수"),
        count("$TOPIC.signals.openCount", "결론 없이 남은 질문·이슈의 수"),
        fieldWithPath("$TOPIC.signals.agendaSequence").description("뿌리 안건의 첫 인용 발화 순번. 뿌리가 없으면 null")
            .docsField(JsonFieldType.NUMBER, format = "int64", nullable = true),
    )

    private fun relationKey(path: String): Array<FieldDescriptor> = arrayOf(
        tsidField("$path.sourceItemId", "관계 출발 항목", DocsFixtures.MEETING_ITEM_ID),
        tsidField("$path.targetItemId", "관계 도착 항목", DocsFixtures.MEETING_ITEM_ID),
        text("$path.kind", "관계 종류. 서버는 해석하지 않습니다"),
    )

    private fun itemIds(path: String, description: String, example: String = DocsFixtures.MEETING_ITEM_ID) =
        fieldWithPath(path).description(description)
            .docsField(
                JsonFieldType.ARRAY,
                itemType = "string",
                itemPattern = DocsFixtures.TSID_PATTERN,
                itemExample = example,
            )

    private fun ordinals(path: String, description: String) = fieldWithPath(path).description(description)
        .docsField(JsonFieldType.ARRAY, itemType = "integer", itemExample = 1)

    private fun count(path: String, description: String) = fieldWithPath(path).description(description)
        .docsField(JsonFieldType.NUMBER, format = "int32", minimum = 0)

    private fun text(path: String, description: String) = fieldWithPath(path).description(description)
        .docsField(JsonFieldType.STRING, minLength = 1)
}
