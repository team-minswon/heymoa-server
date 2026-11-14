package com.heymoa.support.docs

import com.heymoa.analysis.domain.AssigneeType
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.snippet.Attributes

/** 담당 사진 예시. 문서와 문서를 찍는 테스트가 같은 값을 쓰게 한 자리에 둔다. */
const val ASSIGNEE_IMAGE = "https://cdn.example.com/avatars/hong.png"

private val ASSIGNEE_KEYS = listOf("id", "name", "image", "noteId", "label")

/**
 * 할 일 담당 객체. 응답은 사람 `{type, id, name, image?}` 이거나 한 사람으로 풀리지 않은 회의 라벨
 * `{type, noteId, label}` 이고, 없으면 null 입니다. 요청은 받는 키만 [keys] 로 문서화합니다 —
 * `image` 는 응답 전용이라 기본 목록에만 있습니다.
 */
fun assigneeFields(
    path: String,
    description: String,
    request: Boolean = false,
    keys: List<String> = ASSIGNEE_KEYS,
): Array<FieldDescriptor> = arrayOf(
    fieldWithPath(path).description(description)
        .docsField(JsonFieldType.OBJECT, optional = true, nullable = true, contractRequired = !request)
        // 응답의 담당은 어디서나 같은 모양이라 공유 스키마 하나로 낸다. 요청은 받는 키가 자리마다 달라 그대로 둔다.
        .apply {
            if (!request &&
                keys == ASSIGNEE_KEYS
            ) {
                attributes(Attributes.key(DocsAttribute.SCHEMA_REF).value("Assignee"))
            }
        },
    fieldWithPath("$path.type").description("담당 종류")
        .docsField(
            JsonFieldType.STRING,
            optional = true,
            contractRequired = true,
            enumValues = AssigneeType.entries.map { it.name },
        ),
    *keys.map { key ->
        when (key) {
            "id" -> tsidField("$path.id", "사람 담당의 계정·임시 참여자 ID", DocsFixtures.MEMBER_ID, optional = true)

            "noteId" -> tsidField("$path.noteId", "회의 라벨 담당의 회의 ID", DocsFixtures.NOTE_ID, optional = true)

            "name" -> fieldWithPath("$path.name").description("사람 담당의 현재 이름")
                .docsField(JsonFieldType.STRING, optional = true, minLength = 1)

            "image" -> fieldWithPath("$path.image")
                .description("사람 담당의 프로필 이미지 URL. 사진이 없거나 임시 참여자면 키가 빠진다")
                .docsField(
                    JsonFieldType.STRING,
                    optional = true,
                    example = ASSIGNEE_IMAGE,
                )

            else -> fieldWithPath("$path.label").description("회의 라벨 담당의 화자 라벨")
                .docsField(JsonFieldType.STRING, optional = true, minLength = 1, maxLength = 8)
        }
    }.toTypedArray(),
)

fun dueField(path: String, description: String = "기한 날짜. 없으면 null", request: Boolean = false): FieldDescriptor =
    fieldWithPath(path).description(description)
        .docsField(
            JsonFieldType.STRING,
            optional = true,
            nullable = true,
            contractRequired = !request,
            format = "date",
            example = "2026-09-18",
        )
