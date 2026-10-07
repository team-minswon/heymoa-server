package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.dto.NoteListProjection
import com.heymoa.note.application.dto.NoteParticipantProjection
import com.heymoa.note.application.dto.NoteProjection
import com.heymoa.note.application.dto.NoteRecordingMetricProjection
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.application.dto.QNoteParticipantProjection
import com.heymoa.note.application.dto.QNoteProjection
import com.heymoa.note.application.dto.QNoteRecordingMetricProjection
import com.heymoa.note.domain.QNote.Companion.note
import com.heymoa.note.domain.QNoteParticipant.Companion.noteParticipant
import com.heymoa.project.domain.QProject.Companion.project
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.infra.persistence.QTranscriptionSessionEntity.Companion.transcriptionSessionEntity
import com.heymoa.user.domain.QUser.Companion.user
import com.heymoa.workspace.domain.QWorkspaceGuest.Companion.workspaceGuest
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class NoteQueryDaoImpl(private val queryFactory: JPAQueryFactory) : NoteQueryDao {
    private val projection = QNoteProjection(
        note.id,
        note.projectId,
        project.name,
        note.title,
        note.createdAt,
        note.updatedAt,
        note.meetingStatus,
        note.meetingStartedAt,
        note.meetingStartedById,
        user.name,
        user.email,
        user.image,
    )

    override fun findAllByProjectId(projectId: String): List<NoteListProjection> =
        findAllWhere(note.projectId.eq(projectId))

    /**
     * 워크스페이스의 노트 전부. 화면 단위가 워크스페이스인데 엔드포인트가 프로젝트 단위뿐이라
     * web 이 프로젝트 수만큼 팬아웃하고 결과를 **서버와 같은 규칙으로 다시 정렬**하고 있었다.
     *
     * 조립부는 프로젝트 단위와 한 벌이다 — 정렬 규칙이 두 곳에 생기면 팬아웃을 없애도
     * 순서가 갈린다.
     */
    override fun findAllByWorkspaceId(workspaceId: String): List<NoteListProjection> =
        findAllWhere(project.workspaceId.eq(workspaceId))

    private fun findAllWhere(condition: BooleanExpression): List<NoteListProjection> {
        val notes = queryFactory
            .select(projection)
            .from(note)
            .join(project).on(project.id.eq(note.projectId))
            .leftJoin(user).on(user.id.eq(note.meetingStartedById))
            .where(condition)
            .fetch()
        if (notes.isEmpty()) return emptyList()

        val noteIds = notes.map { it.noteId }
        val metricsByNoteId = findRecordingMetrics(noteIds).groupBy { it.noteId }
        // 노트마다 참여자를 조회하면 목록 하나에 쿼리가 노트 수만큼 나간다. 한 번에 긁어 조립한다.
        val participantsByNoteId = findParticipantsByNoteIds(noteIds).groupBy { it.noteId }
        return notes.map { projection ->
            val metrics = metricsByNoteId[projection.noteId].orEmpty()
            val timingSnapshot = metrics.toTimingSnapshot()
            NoteListProjection(
                noteId = projection.noteId,
                projectId = projection.projectId,
                projectName = projection.projectName,
                title = projection.title,
                createdAt = projection.createdAt,
                updatedAt = projection.updatedAt,
                meetingStatus = projection.meetingStatus,
                // 롤링 중 구 인스턴스가 쓴 행에만 세션 기준 fallback 이 필요하다.
                meetingStartedAt = projection.meetingStartedAt ?: timingSnapshot.meetingStartedAt,
                lastRecordedAt = metrics.terminalMetrics().mapNotNull { it.startedAt }.maxOrNull(),
                recordedDurationMs = timingSnapshot.recordedDurationMs,
                activeSessionStartedAt = timingSnapshot.activeSessionStartedAt,
                meetingStartedBy = projection.toStarter(),
                participants = participantsByNoteId[projection.noteId].orEmpty().map { it.toInfo() },
            )
        }.sortedWith(LIST_ORDER)
    }

    /**
     * 워크스페이스 멤버 목록이 아니라 `users`와 조인한다. 워크스페이스를 떠난 사람도 그 회의에
     * 있었던 것은 사실이므로, 멤버십으로 거르면 지난 회의의 참여 기록이 조용히 사라진다.
     *
     * **`leftJoin` 둘이다 (APP-490).** 참여 기록의 주인은 계정과 임시 참여자 중 하나이고, 어느
     * 쪽이든 반대쪽 조인은 안 맞는다. `join`이면 임시 참여자가 **에러도 로그도 없이 목록에서
     * 빠진다** — 만들기는 성공하고 화면에만 안 나오는, 사람이 눈으로 봐야만 잡히는 실패다.
     */
    override fun findParticipantsByNoteIds(noteIds: List<String>): List<NoteParticipantProjection> {
        if (noteIds.isEmpty()) return emptyList()
        val displayName = Expressions.stringTemplate("coalesce({0}, {1})", user.name, workspaceGuest.displayName)
        return queryFactory
            .select(
                QNoteParticipantProjection(
                    noteParticipant.id,
                    noteParticipant.noteId,
                    user.id,
                    workspaceGuest.id,
                    user.name,
                    workspaceGuest.displayName,
                    user.email,
                    user.image,
                ),
            )
            .from(noteParticipant)
            .leftJoin(user).on(user.id.eq(noteParticipant.userId))
            .leftJoin(workspaceGuest).on(workspaceGuest.id.eq(noteParticipant.guestId))
            .where(noteParticipant.noteId.`in`(noteIds))
            // 계정 참여자와 임시 참여자가 한 목록에 섞이므로 채워진 쪽 이름으로 정렬한다.
            // user.name 만 쓰면 임시 참여자가 전부 NULL 이라 한 덩어리로 몰린다.
            .orderBy(displayName.asc(), noteParticipant.id.asc())
            .fetch()
    }

    private fun findRecordingMetrics(noteIds: List<String>) = queryFactory
        .select(
            QNoteRecordingMetricProjection(
                transcriptionSessionEntity.noteId,
                transcriptionSessionEntity.startedAt,
                transcriptionSessionEntity.endedAt,
                transcriptionSessionEntity.status,
                transcriptionSessionEntity.captureSpanSamples,
                transcriptionSessionEntity.sampleRate,
                transcriptionSessionEntity.endReason,
                transcriptionSessionEntity.leaseUntil,
            ),
        )
        .from(transcriptionSessionEntity)
        .where(
            transcriptionSessionEntity.noteId.`in`(noteIds),
            transcriptionSessionEntity.startedAt.isNotNull,
        )
        .fetch()

    override fun findTimingSnapshotByNoteId(noteId: String): NoteTimingSnapshot =
        findRecordingMetrics(listOf(noteId)).toTimingSnapshot()

    override fun findTimingSnapshotsByNoteIds(noteIds: List<String>): Map<String, NoteTimingSnapshot> {
        if (noteIds.isEmpty()) return emptyMap()
        return findRecordingMetrics(noteIds).groupBy {
            it.noteId
        }.mapValues { (_, metrics) -> metrics.toTimingSnapshot() }
    }

    private fun List<NoteRecordingMetricProjection>.toTimingSnapshot() = NoteTimingSnapshot(
        meetingStartedAt = mapNotNull { it.startedAt }.minOrNull(),
        recordedDurationMs = terminalMetrics().sumOf { it.recordedDurationMs() },
        activeSessionStartedAt = filter { it.status == TranscriptionSessionStatus.ACTIVE }
            .mapNotNull { it.startedAt }
            .maxOrNull(),
    )

    private fun List<NoteRecordingMetricProjection>.terminalMetrics() = filter {
        it.status == TranscriptionSessionStatus.COMPLETED || it.status == TranscriptionSessionStatus.INTERRUPTED
    }

    private fun NoteRecordingMetricProjection.recordedDurationMs(): Long {
        val started = startedAt ?: return 0
        val ended = endedAt ?: return 0
        return MeetingAxis.sessionLengthMs(
            started,
            ended,
            captureSpanSamples,
            sampleRate,
            MeetingAxis.abandonedUntil(endReason, ended, leaseUntil),
        )
    }

    companion object {
        /**
         * **기록을 시작한 순서 내림차순.** 회의 목록은 "무엇을 마지막으로 만졌나"가 아니라
         * "언제 열렸나"로 찾는 기록이다. `updatedAt`으로 세우면 제목만 고쳐도 그 노트가 맨 위로
         * 튀어 오른다 — 회의가 열린 순서와 무관한 사건이 순서를 흔든다.
         *
         * 한 번도 기록하지 않은 노트는 시작 시각이 없으므로 만든 시각으로 세운다. `null`을
         * 바닥으로 밀면 방금 만든 노트가 목록 끝에 가라앉아 찾지 못한다.
         *
         * **정렬의 주인은 여기 하나다.** 롤링 중 옛 인스턴스가 쓴 행은 아직 세션 fallback 이
         * 필요해서 DAO의 `orderBy`를 걷어냈다. 두 곳에 순서가 있으면
         * 어느 쪽이 이기는지가 조립 순서에 달린다.
         *
         * ponytail: 프로젝트 단위 전건 조회라 메모리 정렬. 목록에 페이지네이션이 붙으면
         * `min(started_at)` 서브쿼리로 SQL에 내려야 한다.
         */
        private val LIST_ORDER =
            compareByDescending<NoteListProjection> { it.meetingStartedAt ?: it.createdAt }
                .thenByDescending { it.noteId }
    }
}
