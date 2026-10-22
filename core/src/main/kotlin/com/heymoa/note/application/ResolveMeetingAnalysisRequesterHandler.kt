package com.heymoa.note.application

import com.heymoa.note.domain.Note
import com.heymoa.shared.application.ProjectReader
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 자동 분석 요청자를 지금 워크스페이스 멤버인 사람으로 풉니다(APP-1306). 요청자는 접수의 권한 검사와 heymoa-ai 가 서버 내부
 * 지식을 조회할 때의 권한 문맥(`requestedBy`)을 함께 정하므로, 떠난 사람을 그대로 쓰면 접수가 계속 거절됩니다.
 *
 * 후보 순서는 회의 시작자 → 녹음을 시작한 마지막 세션의 시작자 → 가장 먼저 들어온 관리자이고, 모두 지금 멤버여야 합니다.
 * 접수를 잡을 때마다 다시 풉니다. 앞서 풀어 둔 값을 재사용하지 않습니다. 풀린 사람이 직후에 떠나면 접수는 거절되고,
 * 현재 멤버가 다시 요청하는 것이 정상 경로입니다. 제품 사건의 사람이 실제로 누르지 않은 멤버가 될 수 있습니다.
 *
 * 분석 접수와 중지 회의 후속(시험 모드의 요청자 조건, 리마인더 예고·자동 종료 재판정)이 같은 해소기를 쓰도록 노트 쪽에 둡니다.
 */
@Component
class ResolveMeetingAnalysisRequesterHandler(
    private val notes: NoteRepository,
    private val projects: ProjectReader,
    private val members: WorkspaceMemberRepository,
    private val sessions: TranscriptionSessionRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 풀 수 없으면 null 입니다. 분석 접수가 요청자를 정할 때 부르고, 대체·실패를 로그로 남깁니다. */
    fun resolve(note: Note): String? = resolve(note, quiet = false)

    /**
     * 로그 없이 풉니다. 요청자를 정하지 않고 「풀 수 있는가」만 보는 자리(시험 모드 계산·예고 판정·자동 종료 판정)가 씁니다 —
     * 매 틱 후보마다 같은 대체 줄이 쌓이지 않게 하고, 실제 선택은 분석 접수가 [resolve] 로 다시 풀며 한 번 남깁니다.
     */
    fun peek(note: Note): String? = resolve(note, quiet = true)

    fun peek(noteId: String): String? = notes.findById(noteId)?.let(::peek)

    private fun resolve(note: Note, quiet: Boolean): String? {
        val noteId = requireNotNull(note.id)
        val workspaceId = projects.findById(note.projectId)?.workspaceId ?: return null
        val starter = note.meetingStartedById
        if (starter != null && isMember(workspaceId, starter)) return starter
        val lastRecorder = sessions.findAllByNoteIdOrderByStartedAt(noteId)
            .filter { it.startedAt != null }
            .maxByOrNull { requireNotNull(it.startedAt) }
            ?.startedByUserId
        val resolved = lastRecorder?.takeIf { isMember(workspaceId, it) }
            ?: members.findFirstUserIdByRole(workspaceId, WorkspaceMemberRole.ADMIN)
        if (quiet) return resolved
        if (resolved == null) {
            log.info("회의 분석 요청자 해소 실패: noteId={}, reason={}", noteId, "NO_MEMBER_CANDIDATE")
        } else {
            log.info("회의 분석 요청자 대체: noteId={}, userId={}, reason={}", noteId, resolved, "STARTER_NOT_MEMBER")
        }
        return resolved
    }

    private fun isMember(workspaceId: String, userId: String): Boolean =
        members.findByWorkspaceIdAndUserId(workspaceId, userId) != null
}
