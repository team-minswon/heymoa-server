package com.heymoa.workspace.presentation.api

import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath

/** 임시 참여자 목록 응답의 쪽 필드. 공개 경로와 에이전트 내부 경로가 같은 모양을 냅니다. */
internal object WorkspaceGuestDocumentation {
    fun pagingResponseFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("data.totalCount")
            .description("쪽·커서와 무관한 이 워크스페이스의 임시 참여자 전체 수")
            .docsField(JsonFieldType.NUMBER, example = 57, format = "int64", minimum = 0),
        fieldWithPath("data.hasMore")
            .description("뒤에 더 있는지. limit 을 보내지 않았으면 항상 false")
            .docsField(JsonFieldType.BOOLEAN, example = false),
        fieldWithPath("data.nextDisplayName")
            .description("다음 요청의 afterDisplayName. hasMore 가 false 면 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                example = DocsFixtures.GUEST_NAME,
                contractRequired = true,
            ),
        tsidField(
            "data.nextGuestId",
            "다음 요청의 afterGuestId. hasMore 가 false 면 null",
            DocsFixtures.GUEST_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
    )
}
