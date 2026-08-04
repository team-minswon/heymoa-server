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

    @Column(name = "meeting_started_by_user_id", length = 13)
    var meetingStartedById: String? = null
        protected set

    init {
        require(projectId.length == 13) { "프로젝트 ID는 13자리여야 합니다." }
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

    /** 시작하거나 중지한 회의만 종료한다. */
    fun endMeetingBy(userId: String) {
        check(meetingStatus == MeetingStatus.IN_PROGRESS || meetingStatus == MeetingStatus.PAUSED) {
            "시작하거나 중지한 회의만 종료할 수 있습니다."
        }
        meetingStartedById?.let { if (it != userId) throw NotMeetingStarterException() }
        meetingStatus = MeetingStatus.ENDED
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
