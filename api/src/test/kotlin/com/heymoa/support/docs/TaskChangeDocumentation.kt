package com.heymoa.support.docs

import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath

fun externalAgentChangeFields(path: String): Array<FieldDescriptor> = arrayOf(
    fieldWithPath(path)
        .description("지금 판을 외부 에이전트 연결이 썼으면 그 표시. 사람이 이어서 고치거나 다른 쪽이 쓴 판이면 null")
        .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = true),
    fieldWithPath("$path.connectionName")
        .description("그 판을 쓴 연결의 이름(연결을 만든 사람이 붙인 이름). 연결 행이 없으면 null")
        .docsField(JsonFieldType.STRING, optional = true, nullable = true, contractRequired = true, maxLength = 50),
    fieldWithPath("$path.changedAt")
        .description("그 판을 저장한 시각")
        .docsField(
            JsonFieldType.STRING,
            optional = true,
            contractRequired = true,
            example = DocsFixtures.OCCURRED_AT.toString(),
            format = "date-time",
        ),
)

fun taskChangeConnectionFields(path: String, delegationId: String, name: String): Array<FieldDescriptor> = arrayOf(
    fieldWithPath(path)
        .description("외부 에이전트(EXTERNAL_AGENT)가 바꾼 판이면 그 연결. 그 밖의 판이거나 연결 행이 없으면 null")
        .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = true),
    tsidField("$path.delegationId", "연결의 13자리 TSID", delegationId, optional = true, contractRequired = true),
    fieldWithPath("$path.name")
        .description("연결을 만든 사람이 붙인 이름. 회수된 연결도 나온다")
        .docsField(
            JsonFieldType.STRING,
            optional = true,
            contractRequired = true,
            example = name,
            minLength = 1,
            maxLength = 50,
        ),
)
