package com.heymoa.agentcontext.presentation.api

import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath

internal fun agentSpeakerFields(prefix: String) = arrayOf(
    fieldWithPath(prefix).description("현재 원본에서 해석한 화자; 과거 상태 고정 아님")
        .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = true),
    fieldWithPath("$prefix.label").description("원본 라벨; 미지정이면 null")
        .docsField(JsonFieldType.STRING, optional = true, nullable = true, contractRequired = true, example = "S1"),
    tsidField(
        "$prefix.participantId",
        "이 회의의 참여 기록 ID",
        DocsFixtures.PARTICIPANT_ID,
        optional = true,
        nullable = true,
        contractRequired = true,
    ),
    tsidField(
        "$prefix.userId",
        "계정 ID; 손님이면 null",
        DocsFixtures.MEMBER_ID,
        optional = true,
        nullable = true,
        contractRequired = true,
    ),
    tsidField(
        "$prefix.guestId",
        "손님 ID; 계정이면 null",
        DocsFixtures.GUEST_ID,
        optional = true,
        nullable = true,
        contractRequired = true,
    ),
    fieldWithPath("$prefix.name").description("표시 이름; 같은 이름이어도 ID가 다르면 다른 사람")
        .docsField(JsonFieldType.STRING, optional = true, nullable = true, contractRequired = true, example = "발언자"),
)
