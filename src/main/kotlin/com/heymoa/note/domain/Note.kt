package com.heymoa.note.domain

import com.heymoa.common.infra.persistence.AuditableEntity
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

    init {
        require(projectId.length == 13) { "프로젝트 ID는 13자리여야 합니다." }
    }

    fun updateTitle(title: String) {
        this.title = normalizeTitle(title)
    }

    fun endMeeting() {
        require(meetingStatus == MeetingStatus.IN_PROGRESS) { "이미 종료된 회의입니다." }
        meetingStatus = MeetingStatus.ENDED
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
