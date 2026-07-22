package com.heymoa.note.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.note.application.exception.MeetingNotInProgressException
import com.heymoa.note.application.exception.MeetingNotPausedException
import com.heymoa.note.application.exception.NotMeetingStarterException
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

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
    var meetingStatus: MeetingStatus = MeetingStatus.IN_PROGRESS
        protected set

    @Column(name = "meeting_started_by_user_id", length = 13)
    var meetingStartedById: String? = null
        protected set

    init {
        require(projectId.length == 13) { "프로젝트 ID는 13자리여야 합니다." }
    }

    fun updateTitle(title: String) {
        this.title = normalizeTitle(title)
    }

    /** 최초 호출 유저를 시작자로 기록. 이미 있으면 시작자만 통과 (녹음 재시작 게이트). */
    fun startMeetingBy(userId: String) {
        if (meetingStatus != MeetingStatus.IN_PROGRESS) throw MeetingNotInProgressException()
        val starter = meetingStartedById
        if (starter == null) {
            require(userId.length == 13) { "유저 ID는 13자리여야 합니다." }
            meetingStartedById = userId
        } else if (starter != userId) {
            throw NotMeetingStarterException()
        }
    }

    fun pauseMeeting(userId: String) {
        requireStarter(userId)
        if (meetingStatus != MeetingStatus.IN_PROGRESS) throw MeetingNotInProgressException()
        meetingStatus = MeetingStatus.PAUSED
    }

    fun resumeMeeting(userId: String) {
        requireStarter(userId)
        if (meetingStatus != MeetingStatus.PAUSED) throw MeetingNotPausedException()
        meetingStatus = MeetingStatus.IN_PROGRESS
    }

    /**
     * 시작자 null(녹음 전)이면 멤버 누구나 종료 가능 — 빈 노트 정리 허용. PAUSED에서도 종료 가능.
     * 이미 ENDED인 회의를 다시 종료하는 것을 막는 검사는 호출부(EndMeetingService)의 선검사로 남겨둔다 —
     * note 도메인이 analysis 도메인의 MeetingAlreadyEndedException을 참조하면 의존 방향이 어긋나기 때문.
     */
    fun endMeetingBy(userId: String) {
        meetingStartedById?.let { if (it != userId) throw NotMeetingStarterException() }
        // 도메인 불변식 2차 방어 — API 계약의 409(MEETING_ALREADY_ENDED)는 호출부 선검사가 담당하고,
        // 여기 도달하면 선검사를 빠뜨린 프로그래밍 오류다 (analysis 예외를 참조하지 않기 위한 분담).
        check(meetingStatus != MeetingStatus.ENDED) { "이미 종료된 회의입니다." }
        meetingStatus = MeetingStatus.ENDED
    }

    /** ACTIVE 판정 단일 출처 — 공유 챗봇 게이트(APP-105)·web 표시가 이 결과만 소비한다. */
    fun isMeetingActive(): Boolean = meetingStatus == MeetingStatus.IN_PROGRESS && meetingStartedById != null

    private fun requireStarter(userId: String) {
        val starter = meetingStartedById ?: throw NotMeetingStarterException()
        if (starter != userId) throw NotMeetingStarterException()
    }

    companion object {
        const val MAX_TITLE_LENGTH = 200

        fun create(projectId: String, title: String): Note = Note(projectId, title)

        private fun normalizeTitle(value: String): String = value.trim().also {
            require(it.isNotEmpty() && it.length <= MAX_TITLE_LENGTH) {
                "노트 제목은 1~200자여야 합니다."
            }
        }
    }
}
