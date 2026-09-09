package com.heymoa.project.presentation.api

import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.presentation.api.dto.ProjectComparisonReferenceType
import com.heymoa.project.presentation.api.dto.ProjectRelationJudgment
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath

internal object ProjectComparisonDocumentation {
    fun fields(): List<FieldDescriptor> = buildList {
        for (path in listOf("relations", "updates", "additions", "limitations", "unresolved")) {
            add(
                fieldWithPath("result.$path").description("비교 결과 $path")
                    .docsField(
                        JsonFieldType.ARRAY,
                        optional = true,
                        contractRequired = true,
                        itemType = if (path == "limitations") "string" else null,
                    ),
            )
        }
        reference("result.relations[].source", ProjectComparisonReferenceType.REVIEW)
        reference("result.relations[].target", ProjectComparisonReferenceType.APPROVED)
        for (name in listOf("kind", "label", "reason")) {
            text("result.relations[].$name", "생성 당시 관계 $name")
        }
        add(
            fieldWithPath("result.relations[].definitionVersion").description("생성 당시 정의 버전")
                .docsField(
                    JsonFieldType.NUMBER,
                    optional = true,
                    contractRequired = true,
                    minimum = 1,
                    format = "int64",
                ),
        )
        add(
            fieldWithPath("result.relations[].judgment").description("검토 판단 상태")
                .docsField(
                    JsonFieldType.STRING,
                    optional = true,
                    contractRequired = true,
                    enumValues = ProjectRelationJudgment.entries.map { it.name },
                ),
        )
        text(
            "result.relations[].conditions",
            "조건. 미지정은 null",
            nullable = true,
        )
        ids("result.relations[].citations", "보관된 회의 입력 전체에 존재하는 전사 근거")
        ids("result.relations[].approvedEvidence", "승인 항목의 근거")
        reference("result.updates[].target", ProjectComparisonReferenceType.APPROVED)
        add(
            fieldWithPath("result.updates[].support").description("효과를 뒷받침하는 검토 항목. 하나 이상")
                .docsField(
                    JsonFieldType.ARRAY,
                    optional = true,
                    contractRequired = true,
                ),
        )
        support("result.updates[].support[]")
        support("result.additions[].source")
        reference("result.unresolved[].item", ProjectComparisonReferenceType.REVIEW)
        text("result.unresolved[].reason", "미해결 사유")
        text("result.updates[].content", "승인 후 내용. 생략은 미변경, null과 빈 문자열은 거절", required = false)
        add(
            fieldWithPath("result.updates[].current").description("승인 후 현재성. 생략은 미변경, null 거절")
                .docsField(
                    JsonFieldType.BOOLEAN,
                    optional = true,
                ),
        )
        add(
            fieldWithPath("result.updates[].taskStatus").description("승인 후 업무 상태. 생략은 미변경, null 거절")
                .docsField(
                    JsonFieldType.STRING,
                    optional = true,
                    enumValues = KnowledgeTaskStatus.entries.map { it.name },
                ),
        )
        for (effect in listOf("updates", "additions")) {
            text(
                "result.$effect[].assigneeText",
                "담당 원문. 생략은 미변경, null은 해제",
                required = false,
                nullable = true,
            )
            text(
                "result.$effect[].dueText",
                "기한 원문. 생략은 미변경, null은 해제",
                required = false,
                nullable = true,
            )
        }
    }

    private fun MutableList<FieldDescriptor>.reference(path: String, type: ProjectComparisonReferenceType) {
        add(
            fieldWithPath(path).description("저장 원본의 항목 참조")
                .docsField(
                    JsonFieldType.OBJECT,
                    optional = true,
                    contractRequired = true,
                ),
        )
        add(
            fieldWithPath("$path.type").description("참조 구분")
                .docsField(
                    JsonFieldType.STRING,
                    optional = true,
                    contractRequired = true,
                    enumValues = listOf(type.name),
                ),
        )
        add(
            tsidField(
                "$path.itemId",
                "서버 항목 ID",
                DocsFixtures.PROJECT_ID,
                optional = true,
                contractRequired = true,
            ),
        )
        add(
            fieldWithPath("$path.revision").description("요청에 보관된 항목 판")
                .docsField(
                    JsonFieldType.NUMBER,
                    optional = true,
                    contractRequired = true,
                    minimum = 1,
                    format = "int64",
                ),
        )
    }

    private fun MutableList<FieldDescriptor>.support(path: String) {
        if (!path.endsWith("[]")) {
            add(
                fieldWithPath(path).description("효과의 검토 출처")
                    .docsField(
                        JsonFieldType.OBJECT,
                        optional = true,
                        contractRequired = true,
                    ),
            )
        }
        reference("$path.item", ProjectComparisonReferenceType.REVIEW)
        ids("$path.citations", "보관된 회의 입력 전체에 존재하는 전사 근거. 하나 이상")
    }

    private fun MutableList<FieldDescriptor>.ids(path: String, description: String) {
        add(
            fieldWithPath(path).description(description).docsField(
                JsonFieldType.ARRAY,
                optional = true,
                contractRequired = true,
                itemType = "string",
                itemPattern = "^[0-9A-HJKMNP-TV-Z]{13}$",
                itemExample = DocsFixtures.NOTE_ID,
            ),
        )
    }

    private fun MutableList<FieldDescriptor>.text(
        path: String,
        description: String,
        required: Boolean = true,
        nullable: Boolean = false,
    ) {
        add(
            fieldWithPath(path).description(description)
                .docsField(
                    JsonFieldType.STRING,
                    optional = true,
                    contractRequired = required,
                    nullable = nullable,
                    minLength = 1,
                ),
        )
    }
}
