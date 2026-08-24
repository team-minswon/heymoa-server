package com.heymoa.note.domain

import com.heymoa.common.domain.singleLine
import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.note.application.exception.NotMeetingStarterException
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "notes")
class Note private constructor(
    @Column(length = 13, nullable = false)
    val projectId: String,
    title: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = MAX_TITLE_LENGTH, nullable = false)
    var title: String = normalizeTitle(title)
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var meetingStatus: MeetingStatus = MeetingStatus.NOT_STARTED
        protected set

    /**
     * 회의 종료 시각입니다 (APP-451). `null` 은 아직 안 끝났거나 `V29` 이전에 끝난 회의입니다.
     *
     * 시작 시각은 세션에서 파생하는데 이것만 컬럼인 이유는, 세션 종료가 회의 종료가 아니라
     * 파생할 원천이 없기 때문입니다.
     */
    @Column(name = "meeting_ended_at")
    var meetingEndedAt: Instant? = null
        protected set

    @Column(name = "meeting_started_by_user_id", length = 13)
    var meetingStartedById: String? = null
        protected set

    /**
     * 봉인 판정 (APP-414). `null` 은 오류가 아니라 **아직 판정 전**이라는 뜻이다 —
     * 회의가 진행 중이거나, 끝났지만 봉인이 아직 안 찍혔다.
     *
     * 실제 판정은 [APP-417] 이 세션 종료와 함께 찍는다.
     */
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    var recordingSeal: RecordingSeal? = null
        protected set

    /**
     * 소리가 S3 에 남았나 (APP-416). **`false` 면 화자 분리를 못 한다.**
     *
     * 옛 노트는 전사만 있고 소리가 없다 — 「봉인은 COMPLETE 인데 조립은 못 한다」가 정상 조합이다.
     */
    @Column(nullable = false)
    var audioRetained: Boolean = false
        protected set

    init {
        require(projectId.length == 13) { "프로젝트 ID는 13자리여야 합니다." }
    }

    /** 조각이 하나라도 내구 저장되면 켠다. 한 번 켜지면 안 꺼진다 — 소리는 안 사라진다. */
    fun markAudioRetained() {
        audioRetained = true
    }

    /**
     * 봉인 도장을 찍는다 (APP-417).
     *
     * **`TRUNCATED` 는 덮고 `COMPLETE` 는 안 덮는다.** 회의에 세션이 여럿이면 하나만 잘려도 그
     * 회의는 잘린 것이고, 뒤에 멀쩡한 세션이 붙는다고 그 사실이 없어지지 않는다.
     *
     * 워치독과 정상 종료가 경합해도 이 규칙이면 결과가 같다 — 순서를 안 탄다.
     */
    fun seal(seal: RecordingSeal) {
        if (seal == RecordingSeal.TRUNCATED || recordingSeal == null) {
            recordingSeal = seal
        }
    }

    fun updateTitle(title: String) {
        this.title = normalizeTitle(title)
    }

    /** 최초 호출 유저를 시작자로 기록하고, 중지된 회의를 재개한다. */
    fun startMeetingBy(userId: String) {
        check(meetingStatus == MeetingStatus.NOT_STARTED || meetingStatus == MeetingStatus.PAUSED) {
            "시작하거나 재개할 수 있는 회의가 아닙니다."
        }
        val starter = meetingStartedById
        if (starter == null) {
            require(userId.length == 13) { "유저 ID는 13자리여야 합니다." }
            meetingStartedById = userId
        } else if (starter != userId) {
            throw NotMeetingStarterException()
        }
        meetingStatus = MeetingStatus.IN_PROGRESS
    }

    /** 진행 중인 회의만 중지한다. 종료 뒤 늦게 도착한 중지 콜백은 흡수한다. */
    fun pauseMeeting() {
        if (meetingStatus == MeetingStatus.IN_PROGRESS) {
            meetingStatus = MeetingStatus.PAUSED
        }
    }

    /**
     * 시작하거나 중지한 회의만 종료합니다.
     *
     * 종료 시각을 상태와 같은 자리에서 찍습니다 — 둘이 갈리면 `ENDED` 인데 시각이 없는 행이
     * 생기고, discovery 의 최근 종료 창이 그 회의를 영영 못 봅니다.
     */
    fun endMeetingBy(userId: String, endedAt: Instant) {
        check(meetingStatus == MeetingStatus.IN_PROGRESS || meetingStatus == MeetingStatus.PAUSED) {
            "시작하거나 중지한 회의만 종료할 수 있습니다."
        }
        meetingStartedById?.let { if (it != userId) throw NotMeetingStarterException() }
        meetingStatus = MeetingStatus.ENDED
        meetingEndedAt = endedAt
    }

    /** ACTIVE 판정 단일 출처 — 공유 챗봇 게이트(APP-105)·web 표시가 이 결과만 소비한다. */
    fun isMeetingActive(): Boolean = meetingStatus == MeetingStatus.IN_PROGRESS

    companion object {
        const val MAX_TITLE_LENGTH = 200

        fun create(projectId: String, title: String): Note = Note(projectId, title)

        private fun normalizeTitle(value: String): String = singleLine(value).also {
            require(it.isNotEmpty() && it.length <= MAX_TITLE_LENGTH) {
                "노트 제목은 1~200자여야 합니다."
            }
        }
    }
}
