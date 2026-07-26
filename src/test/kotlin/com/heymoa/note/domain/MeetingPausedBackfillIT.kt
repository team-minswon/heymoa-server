package com.heymoa.note.domain

import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.jdbc.core.JdbcTemplate

/**
 * V16 백필이 실제로 `PAUSED` 행을 되돌리는지 본다 (APP-218).
 *
 * **테스트 컨테이너는 빈 DB로 시작하므로 마이그레이션이 지나갈 때 되돌릴 행이 없다** — 그래서
 * 정작 프로덕션에서 유일하게 중요한 문장이 한 번도 실행되지 않는다. 여기서는 `PAUSED` 행을
 * 직접 넣고 마이그레이션 파일의 SQL을 그대로 돌려, 테이블·컬럼명과 조건이 맞는지 확인한다.
 *
 * 엔티티로는 `PAUSED`를 만들 수 없다(enum에서 지웠다). raw SQL로 넣는 것이 과거 데이터를
 * 재현하는 유일한 방법이다.
 */
class MeetingPausedBackfillIT(
    private val jdbcTemplate: JdbcTemplate,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `PAUSED로 남은 노트를 IN_PROGRESS로 되돌리고 엔티티로 읽을 수 있다`() {
        val noteId = saveNoteId()
        jdbcTemplate.update("UPDATE notes SET meeting_status = 'PAUSED' WHERE id = ?", noteId)

        jdbcTemplate.execute(backfillStatement())

        assertThat(readStatusColumn(noteId)).isEqualTo("IN_PROGRESS")
        // enum 역직렬화까지 확인한다 — 되돌리지 않으면 여기서 터지는 것이 프로덕션 증상이다.
        assertThat(noteJpaRepository.findByIdOrNull(noteId)?.meetingStatus)
            .isEqualTo(MeetingStatus.IN_PROGRESS)
    }

    @Test
    fun `종료된 회의는 건드리지 않는다`() {
        val noteId = saveNoteId()
        jdbcTemplate.update("UPDATE notes SET meeting_status = 'ENDED' WHERE id = ?", noteId)

        jdbcTemplate.execute(backfillStatement())

        assertThat(readStatusColumn(noteId)).isEqualTo("ENDED")
    }

    private fun readStatusColumn(noteId: String) = jdbcTemplate.queryForObject(
        "SELECT meeting_status FROM notes WHERE id = ?",
        String::class.java,
        noteId,
    )

    /** 마이그레이션 파일에서 UPDATE 문을 그대로 읽는다 — 손으로 옮겨 적으면 파일과 갈라진다. */
    private fun backfillStatement(): String {
        val sql = requireNotNull(javaClass.getResource("/db/migration/V16__drop_meeting_paused_status.sql")) {
            "V16 마이그레이션 파일을 찾지 못했습니다."
        }.readText()
        return sql.lineSequence()
            .filterNot { it.trimStart().startsWith("--") }
            .joinToString("\n")
            .split(";")
            .map { it.trim() }
            .single { it.startsWith("UPDATE") }
    }

    private fun saveNoteId(): String {
        val workspace = workspaceJpaRepository.save(Workspace.create("워크스페이스"))
        val project = projectJpaRepository.save(Project.create(requireNotNull(workspace.id), "프로젝트"))
        val note = noteJpaRepository.save(Note.create(requireNotNull(project.id), "회의"))
        return requireNotNull(note.id)
    }
}
