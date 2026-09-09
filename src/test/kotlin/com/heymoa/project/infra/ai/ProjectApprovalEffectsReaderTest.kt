package com.heymoa.project.infra.ai

import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.project.application.dto.ProjectApprovalTextChange
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import jakarta.validation.Validation
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ProjectApprovalEffectsReaderTest {
    private val mapper = jacksonObjectMapper()
    private val reader =
        ProjectApprovalEffectsReader(
            mapper,
            ProjectComparisonApprovalReader(
                ProjectAnalysisResponseReader(mapper, Validation.buildDefaultValidatorFactory().validator),
            ),
        )
    private val body = requireNotNull(
        javaClass.getResource("/fixtures/project-ready-comparison-exchange/callback.json"),
    ).readText()

    @Test
    fun `실제 교환의 근거 추가는 기존 값 변경을 합성하지 않습니다`() {
        val update = reader.read(body).updates.single()
        assertThat(update.target.itemId).isEqualTo("0RJBGQYR0RC7S")
        assertThat(update.support.single().review.itemId).isEqualTo("0RJBGQYMVY42T")
        assertThat(update.support.single().citations).containsExactly("0RJBGQY0CRC5Z")
        assertThat(update.content).isNull()
        assertThat(update.current).isNull()
        assertThat(update.taskStatus).isNull()
        assertThat(update.assignee).isNull()
        assertThat(update.due).isNull()
    }

    @Test
    fun `담당과 기한의 명시 null은 생략과 구별해 해제로 복원합니다`() {
        val changed = mapper.readTree(body) as ObjectNode
        (changed["result"]["updates"][0] as ObjectNode).putNull("assigneeText").putNull("dueText")
        val update = reader.read(changed.toString()).updates.single()
        assertThat(update.assignee).isEqualTo(ProjectApprovalTextChange(null))
        assertThat(update.due).isEqualTo(ProjectApprovalTextChange(null))
    }

    @Test
    fun `명시한 값만 변경 효과로 복원합니다`() {
        val changed = mapper.readTree(body) as ObjectNode
        (changed["result"]["updates"][0] as ObjectNode).put("content", "보강한 내용")
            .put("current", false).put("assigneeText", "확인한 담당 표현").putNull("dueText")
        val update = reader.read(changed.toString()).updates.single()
        assertThat(update.content).isEqualTo("보강한 내용")
        assertThat(update.current).isFalse()
        assertThat(update.assignee).isEqualTo(ProjectApprovalTextChange("확인한 담당 표현"))
        assertThat(update.due).isEqualTo(ProjectApprovalTextChange(null))
    }

    @Test
    fun `허용하지 않는 null과 타입 및 참조 태그와 필수 목록 누락을 거절합니다`() {
        val changes: List<(ObjectNode) -> Unit> = listOf(
            { it.putNull("content") },
            { it.putNull("current") },
            { it.putNull("taskStatus") },
            { it.put("current", "false") },
            { it.put("assigneeText", 123) },
            { (it["target"] as ObjectNode).put("type", "REVIEW") },
            { it.remove("support") },
        )
        changes.forEach { change ->
            val changed = mapper.readTree(body) as ObjectNode
            change(changed["result"]["updates"][0] as ObjectNode)
            assertThatThrownBy {
                reader.read(changed.toString())
            }.isInstanceOf(ProjectKnowledgeUnavailableException::class.java)
        }
    }
}
