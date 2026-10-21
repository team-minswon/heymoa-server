package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.dto.NoteListCursor
import com.heymoa.note.application.dto.NoteListPage
import com.heymoa.note.application.dto.NoteListProjection
import com.heymoa.note.application.dto.NoteParticipantProjection
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.note.infra.persistence.QNoteParticipantEntity.Companion.noteParticipantEntity
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.infra.persistence.QTranscriptionSessionEntity.Companion.transcriptionSessionEntity
import com.heymoa.workspace.infra.persistence.MemberNameExpressions
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Instant
import com.heymoa.project.infra.persistence.QProjectEntity.Companion.projectEntity as project
import com.heymoa.user.infra.persistence.QUserEntity.Companion.userEntity as user
import com.heymoa.workspace.infra.persistence.QWorkspaceGuestEntity.Companion.workspaceGuestEntity as workspaceGuest
import com.heymoa.workspace.infra.persistence.QWorkspaceMemberEntity.Companion.workspaceMemberEntity as workspaceMember

@Repository
class NoteQueryDaoImpl(private val queryFactory: JPAQueryFactory) : NoteQueryDao {
    private val sortedAt = NoteSortExpressions.sortedAt

    private val projection = QNoteRow(
        noteEntity.id,
        noteEntity.projectId,
        project.name,
        noteEntity.title,
        noteEntity.createdAt,
        noteEntity.updatedAt,
        noteEntity.meetingStatus,
        noteEntity.meetingStartedAt,
        noteEntity.meetingStartedById,
        // 회의를 시작한 사람도 이 워크스페이스에서 보이는 이름으로 그린다(APP-1204)
        MemberNameExpressions.effective(workspaceMember, user.name),
        user.email,
        user.image,
        sortedAt,
    )

    override fun findPageByProjectId(
        projectId: String,
        limit: Int?,
        after: NoteListCursor?,
        meetingStatus: MeetingStatus?,
    ): NoteListPage = findPageWhere(noteEntity.projectId.eq(projectId), limit, after, meetingStatus)

    /**
     * 워크스페이스의 노트. 화면 단위가 워크스페이스인데 엔드포인트가 프로젝트 단위뿐이라
     * web 이 프로젝트 수만큼 팬아웃하고 결과를 **서버와 같은 규칙으로 다시 정렬**하고 있었다.
     *
     * 조립부는 프로젝트 단위와 한 벌이다 — 정렬 규칙이 두 곳에 생기면 팬아웃을 없애도
     * 순서가 갈린다.
     */
    override fun findPageByWorkspaceId(
        workspaceId: String,
        limit: Int?,
        after: NoteListCursor?,
        meetingStatus: MeetingStatus?,
    ): NoteListPage = findPageWhere(project.workspaceId.eq(workspaceId), limit, after, meetingStatus)

    /**
     * 정렬과 자르기는 DB 가 하고, 한 건 더 읽어 `hasMore` 를 센다. [limit] 이 null 이면 [after] 뒤의 **전건**이다
     * (커서도 없으면 처음부터 전건). 참여자·녹음 지표는 **자른 쪽의 노트에만** 붙인다.
     * 정렬 식은 [NoteSortExpressions.sortedAt] 이고 아래 조립부의 `meetingStartedAt ?: createdAt` 과 같은 값이다.
     * [meetingStatus] 는 자르기 전 조건이다 — 자른 뒤 거르면 뒤쪽 쪽의 노트가 빠진다.
     */
    private fun findPageWhere(
        condition: BooleanExpression,
        limit: Int?,
        after: NoteListCursor?,
        meetingStatus: MeetingStatus?,
    ): NoteListPage {
        val query = queryFactory
            .select(projection)
            .from(noteEntity)
            .join(project).on(project.id.eq(noteEntity.projectId))
            .leftJoin(user).on(user.id.eq(noteEntity.meetingStartedById))
            .leftJoin(workspaceMember)
            .on(workspaceMember.userId.eq(user.id).and(workspaceMember.workspaceId.eq(project.workspaceId)))
            .where(condition, olderThan(after), meetingStatus?.let { noteEntity.meetingStatus.eq(it) })
            .orderBy(sortedAt.desc(), noteEntity.id.desc())
        if (limit != null) query.limit(limit + 1L)
        val fetched = query.fetch()
        val hasMore = limit != null && fetched.size > limit
        val notes = if (hasMore) fetched.take(limit!!) else fetched
        if (notes.isEmpty()) return NoteListPage(emptyList(), false, null)

        val noteIds = notes.map { it.noteId }
        val metricsByNoteId = findRecordingMetrics(noteIds).groupBy { it.noteId }
        // 노트마다 참여자를 조회하면 목록 하나에 쿼리가 노트 수만큼 나간다. 한 번에 긁어 조립한다.
        val participantsByNoteId = findParticipantsByNoteIds(noteIds).groupBy { it.noteId }
        return assemblePage(notes, hasMore, limit, metricsByNoteId, participantsByNoteId)
    }

    /**
     * 쪽을 자른 행에 지표·참여자를 붙여 쪽을 만든다. DB 를 안 만지는 순수 조립이라 시험이 직접 부른다.
     *
     * - **커서**는 쪽을 자른 쿼리가 준 정렬 키([NoteRow.sortedAt])다. 지표는 별도 쿼리라 그 사이 세션이 시작되면
     *   조립된 `meetingStartedAt` 이 달라질 수 있고, 그 값으로 커서를 만들면 다음 쪽이 중복·누락된다.
     * - **[limit] 이 없으면 조립이 끝난 뒤 다시 정렬한다.** 전건 조회는 전부터 `조립된 meetingStartedAt ?: createdAt`
     *   내림차순이었다. 두 쿼리 사이에 세션이 시작돼 보정 값이 달라져도 그 순서를 지킨다. [limit] 이 있으면 SQL 순서를
     *   그대로 둔다 — 쪽 경계와 커서가 같은 정렬 키를 봐야 하기 때문이다.
     */
    fun assemblePage(
        rows: List<NoteRow>,
        hasMore: Boolean,
        limit: Int?,
        metricsByNoteId: Map<String, List<NoteRecordingMetricRow>>,
        participantsByNoteId: Map<String, List<NoteParticipantProjection>>,
    ): NoteListPage {
        val assembled = rows.map { projection ->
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
                // 지표 행은 started_at 이 있는 세션만이라 READY 만료 시도는 여기 없다.
                pausedAt = if (projection.meetingStatus == MeetingStatus.PAUSED) {
                    metrics.maxByOrNull { requireNotNull(it.startedAt) }?.endedAt
                } else {
                    null
                },
                meetingStartedBy = projection.toStarter(),
                participants = participantsByNoteId[projection.noteId].orEmpty().map { it.toInfo() },
            )
        }
        val nextCursor = if (hasMore) rows.last().let { NoteListCursor(it.sortedAt, it.noteId) } else null
        return NoteListPage(if (limit == null) assembled.sortedWith(LIST_ORDER) else assembled, hasMore, nextCursor)
    }

    /** 내림차순이므로 「뒤」가 더 오래된 쪽이다. 정렬 키가 같으면 id 로 가른다. */
    private fun olderThan(after: NoteListCursor?): BooleanExpression? {
        if (after == null) return null
        return sortedAt.lt(after.sortedAt).or(sortedAt.eq(after.sortedAt).and(noteEntity.id.lt(after.noteId)))
    }

    /**
     * 워크스페이스 멤버 목록이 아니라 `users`와 조인한다. 워크스페이스를 떠난 사람도 그 회의에
     * 있었던 것은 사실이므로, 멤버십으로 거르면 지난 회의의 참여 기록이 조용히 사라진다.
     *
     * **`leftJoin` 둘이다 (APP-490).** 참여 기록의 주인은 계정과 임시 참여자 중 하나이고, 어느
     * 쪽이든 반대쪽 조인은 안 맞는다. `join`이면 임시 참여자가 **에러도 로그도 없이 목록에서
     * 빠진다** — 만들기는 성공하고 화면에만 안 나오는, 사람이 눈으로 봐야만 잡히는 실패다.
     */
    override fun findParticipantsByNoteIds(
        noteIds: List<String>,
        participantIds: Collection<String>?,
    ): List<NoteParticipantProjection> {
        if (noteIds.isEmpty()) return emptyList()
        // 계정 참여자는 이 워크스페이스에서 보이는 이름(표시 이름, 없으면 계정 이름)이다(APP-1204).
        // 멤버십도 leftJoin 이다 — 떠난 사람은 표시 이름이 없으니 계정 이름으로 남는다.
        val userName = MemberNameExpressions.effective(workspaceMember, user.name)
        val displayName = MemberNameExpressions.orGuest(workspaceMember, user.name, workspaceGuest.displayName)
        return queryFactory
            .select(
                QNoteParticipantRow(
                    noteParticipantEntity.id,
                    noteParticipantEntity.noteId,
                    user.id,
                    workspaceGuest.id,
                    userName,
                    workspaceGuest.displayName,
                    user.email,
                    user.image,
                ),
            )
            .from(noteParticipantEntity)
            .leftJoin(user).on(user.id.eq(noteParticipantEntity.userId))
            .leftJoin(workspaceGuest).on(workspaceGuest.id.eq(noteParticipantEntity.guestId))
            .join(noteEntity).on(noteEntity.id.eq(noteParticipantEntity.noteId))
            .join(project).on(project.id.eq(noteEntity.projectId))
            .leftJoin(workspaceMember)
            .on(workspaceMember.userId.eq(user.id).and(workspaceMember.workspaceId.eq(project.workspaceId)))
            .where(
                noteParticipantEntity.noteId.`in`(noteIds),
                participantIds?.let {
                    noteParticipantEntity.id.`in`(it)
                },
            )
            // 계정 참여자와 임시 참여자가 한 목록에 섞이므로 채워진 쪽 이름으로 정렬한다.
            // user.name 만 쓰면 임시 참여자가 전부 NULL 이라 한 덩어리로 몰린다.
            .orderBy(displayName.asc(), noteParticipantEntity.id.asc())
            .fetch()
            .map { it.toProjection() }
    }

    private fun findRecordingMetrics(noteIds: List<String>) = queryFactory
        .select(
            QNoteRecordingMetricRow(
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

    private fun List<NoteRecordingMetricRow>.toTimingSnapshot() = NoteTimingSnapshot(
        meetingStartedAt = mapNotNull { it.startedAt }.minOrNull(),
        recordedDurationMs = terminalMetrics().sumOf { it.recordedDurationMs() },
        activeSessionStartedAt = filter { it.status == TranscriptionSessionStatus.ACTIVE }
            .mapNotNull { it.startedAt }
            .maxOrNull(),
        // 지표 행은 started_at 이 있는 세션만이라 READY 만료 시도는 여기 없다
        lastRecordedEndedAt = maxByOrNull { requireNotNull(it.startedAt) }?.endedAt,
    )

    private fun List<NoteRecordingMetricRow>.terminalMetrics() = filter {
        it.status == TranscriptionSessionStatus.COMPLETED || it.status == TranscriptionSessionStatus.INTERRUPTED
    }

    private fun NoteRecordingMetricRow.recordedDurationMs(): Long {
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

    private companion object {
        /** 전건 조회의 정렬. 쪽으로 끊을 때는 SQL 의 [NoteSortExpressions.sortedAt] 이 같은 키로 정렬한다. */
        val LIST_ORDER = compareByDescending<NoteListProjection> { it.meetingStartedAt ?: it.createdAt }
            .thenByDescending { it.noteId }
    }
}
