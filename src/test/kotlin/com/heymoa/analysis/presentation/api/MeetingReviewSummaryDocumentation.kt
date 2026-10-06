package com.heymoa.analysis.presentation.api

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
        text("$TOPIC.title", "AI 가 쓴 주제 제목"),
        tsidField(
            "$TOPIC.agendaItemId",
            "이 주제의 안건 항목. 안건 없이 묶인 주제면 null",
            DocsFixtures.MEETING_ITEM_ID,
            nullable = true,
        ),
        tsidField(
            "$TOPIC.centerItemId",
            "그래프에서 가운데 둘 항목. 안건 요약이면 안건 항목과 같고, 없으면 null",
            DocsFixtures.MEETING_ITEM_ID,
            nullable = true,
        ),
        fieldWithPath(
            "$TOPIC.members",
        ).description("이 주제에 소속된 검토 항목. 분석이 묶은 항목 뒤에 사람이 이 주제에서 추가한 항목이 붙습니다").type(JsonFieldType.ARRAY),
        tsidField("$TOPIC.members[].itemId", "검토 항목 ID", DocsFixtures.MEETING_ITEM_ID),
        fieldWithPath("$TOPIC.members[].kind").description("항목 종류")
            .docsField(JsonFieldType.STRING, enumValues = ProposalKind.entries.map { it.name }),
        itemIds("$TOPIC.alsoItemIds", "이 주제에도 걸치지만 다른 주제에 소속된 항목. 안건 요약에서는 빈 배열"),
        fieldWithPath("$TOPIC.relations").description("양 끝이 이 주제의 항목인 회의 안 관계. 없으면 빈 배열").type(JsonFieldType.ARRAY),
        *relationKey("$TOPIC.relations[]"),
        text("$TOPIC.relations[].label", "관계 이름"),
        fieldWithPath("$TOPIC.sentences").description("주제 서술 문장").type(JsonFieldType.ARRAY),
        text("$TOPIC.sentences[].text", "문장"),
        itemIds("$TOPIC.sentences[].itemIds", "이 문장이 말하는 항목"),
        itemIds("$TOPIC.openItemIds", "결론 없이 남은 질문·이슈 항목"),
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

    private fun text(path: String, description: String) = fieldWithPath(path).description(description)
        .docsField(JsonFieldType.STRING, minLength = 1)
}
