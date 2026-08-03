package com.heymoa.acceptance

import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.NoteSteps
import com.heymoa.support.acceptance.WorkspaceSteps
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test

/**
 * 노트를 만들고 → 목록에서 찾고 → 상세를 보고 → 제목을 바꾸기까지.
 *
 * 각 API는 `NoteControllerDocsTest`가 개별로 문서화하고 검증한다. 여기서 보는 것은
 * **만든 노트가 목록·상세·수정을 거쳐 같은 것으로 이어지는가**다 — 그리고 제목 정규화(앞뒤 공백
 * 제거)가 생성과 수정 **양쪽에서** 같게 도는가.
 */
class NoteAcceptanceTest(private val 워크스페이스: WorkspaceSteps, private val 노트: NoteSteps) : AbstractAcceptanceTest() {
    @Test
    fun `만든 노트를 목록과 상세로 찾고 제목을 바꾸면 저장된 값까지 바뀐다`() {
        val 사용자 = 워크스페이스.사용자를_만든다("작성자", "writer@example.com")
        val 제품팀 = 워크스페이스.워크스페이스를_만든다("제품팀")
        워크스페이스.참여시킨다(제품팀, 사용자, WorkspaceMemberRole.MEMBER)
        val 출시 = 노트.프로젝트를_만든다(제품팀, "출시")

        val 노트ID = 노트.노트를_만든다(사용자, 출시, " 주간 회의 ")

        노트.노트_목록을_조회한다(사용자, 출시)
            .statusCode(200)
            .body("data.notes[0].noteId", equalTo(노트ID))

        노트.노트를_조회한다(사용자, 노트ID)
            .statusCode(200)
            .body("data.title", equalTo("주간 회의"))

        노트.노트_제목을_바꾼다(사용자, 노트ID, " 변경 ")
            .statusCode(200)
            .body("data.title", equalTo("변경"))

        assertThat(노트.저장된_제목(노트ID)).isEqualTo("변경")
    }
}
