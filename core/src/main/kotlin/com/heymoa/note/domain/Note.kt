package com.heymoa.note.domain

import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.singleLine
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

class Note private constructor(
    val id: String?,
    val projectId: String,
    title: String,
    meetingStatus: MeetingStatus,
    meetingStartedAt: Instant?,
    meetingEndedAt: Instant?,
    meetingStartedById: String?,
    language: Language?,
    recordingSeal: RecordingSeal?,
    audioRetained: Boolean,
    contextTopic: String?,
    contextBackground: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
    businessStartedAt: Instant?,
) {
    var title: String = singleLine(title).also { require(it.length <= MAX_TITLE_LENGTH) }
        private set

    var meetingStatus: MeetingStatus = meetingStatus
        private set

    var meetingStartedAt: Instant? = meetingStartedAt
        private set

    var meetingEndedAt: Instant? = meetingEndedAt
        private set

    var businessStartedAt: Instant? = businessStartedAt
        private set

    val displayStartedAt: Instant?
        get() = if (meetingStatus == MeetingStatus.ENDED &&
            meetingStartedAt != null
        ) {
            businessStartedAt ?: meetingStartedAt
        } else {
            meetingStartedAt
        }

    val displayEndedAt: Instant?
        get() {
            if (meetingStatus != MeetingStatus.ENDED) return meetingEndedAt
            val start = meetingStartedAt ?: return meetingEndedAt
            val end = meetingEndedAt ?: return null
            return businessStartedAt?.plus(Duration.between(start, end))?.truncatedTo(ChronoUnit.MICROS) ?: end
        }

    fun scheduleBusinessTime(startedAt: Instant) {
        check(meetingStatus == MeetingStatus.NOT_STARTED && meetingStartedAt == null) {
            "녹음을 시작한 회의의 업무 날짜는 바꿀 수 없습니다."
        }
        businessStartedAt = startedAt.truncatedTo(ChronoUnit.MICROS)
    }

    var meetingStartedById: String? = meetingStartedById
        private set

    var language: Language? = language
        private set

    var recordingSeal: RecordingSeal? = recordingSeal
        private set

    var audioRetained: Boolean = audioRetained
        private set

    var contextTopic: String? = contextTopic
        private set

    var contextBackground: String? = contextBackground
        private set

    fun updateContext(topic: String?, background: String?) {
        contextTopic = topic?.let(::singleLine)?.takeIf { it.isNotEmpty() }?.also {
            require(it.length <= MAX_CONTEXT_TOPIC_LENGTH) { "회의 주제는 200자 이하여야 합니다." }
        }
        // NUL 은 PostgreSQL 문자열에 저장할 수 없습니다
        contextBackground = background?.replace("\u0000", "")?.trim()?.takeIf { it.isNotEmpty() }?.also {
            require(it.length <= MAX_CONTEXT_BACKGROUND_LENGTH) { "회의 배경은 1,000자 이하여야 합니다." }
        }
    }

    fun markAudioRetained() {
        audioRetained = true
    }

    fun seal(seal: RecordingSeal) {
        if (seal == RecordingSeal.TRUNCATED || recordingSeal == null) {
            recordingSeal = seal
        }
    }

    fun updateTitle(title: String) {
        this.title = normalizeTitle(title)
    }

    fun startMeetingBy(userId: String, language: Language? = null) {
        check(meetingStatus == MeetingStatus.NOT_STARTED || meetingStatus == MeetingStatus.PAUSED) {
            "시작하거나 재개할 수 있는 회의가 아닙니다."
        }
        if (meetingStartedById == null) {
            meetingStartedById = userId
            this.language = language
        }
        meetingStatus = MeetingStatus.IN_PROGRESS
    }

    fun markMeetingStartedAt(startedAt: Instant) {
        if (meetingStartedAt == null) meetingStartedAt = startedAt
    }

    fun pauseMeeting() {
        if (meetingStatus == MeetingStatus.IN_PROGRESS) {
            meetingStatus = MeetingStatus.PAUSED
        }
    }

    fun endBlock(isRecording: () -> Boolean): EndBlock? = when (meetingStatus) {
        MeetingStatus.ENDED -> EndBlock.ALREADY_ENDED
        MeetingStatus.NOT_STARTED -> EndBlock.NOT_STARTED
        MeetingStatus.IN_PROGRESS -> if (isRecording()) EndBlock.RECORDING else null
        MeetingStatus.PAUSED -> null
    }

    fun endMeeting(endedAt: Instant) {
        check(meetingStatus == MeetingStatus.IN_PROGRESS || meetingStatus == MeetingStatus.PAUSED) {
            "시작하거나 중지한 회의만 종료할 수 있습니다."
        }
        meetingStatus = MeetingStatus.ENDED
        meetingEndedAt = endedAt
    }

    fun isMeetingActive(): Boolean = meetingStatus == MeetingStatus.IN_PROGRESS

    companion object {
        const val MAX_TITLE_LENGTH = 200
        const val MAX_CONTEXT_TOPIC_LENGTH = 200
        const val MAX_CONTEXT_BACKGROUND_LENGTH = 1_000

        fun create(projectId: String, title: String): Note = Note(
            id = null,
            projectId = projectId,
            title = normalizeTitle(title),
            meetingStatus = MeetingStatus.NOT_STARTED,
            meetingStartedAt = null,
            meetingEndedAt = null,
            meetingStartedById = null,
            language = null,
            recordingSeal = null,
            audioRetained = false,
            contextTopic = null,
            contextBackground = null,
            createdAt = null,
            updatedAt = null,
            businessStartedAt = null,
        )

        fun restore(
            id: String,
            projectId: String,
            title: String,
            meetingStatus: MeetingStatus,
            meetingStartedAt: Instant?,
            meetingEndedAt: Instant?,
            meetingStartedById: String?,
            recordingSeal: RecordingSeal?,
            audioRetained: Boolean,
            contextTopic: String?,
            contextBackground: String?,
            createdAt: Instant,
            updatedAt: Instant,
            language: Language? = null,
            businessStartedAt: Instant? = null,
        ): Note = Note(
            id, projectId, title, meetingStatus, meetingStartedAt, meetingEndedAt, meetingStartedById, language,
            recordingSeal, audioRetained, contextTopic, contextBackground, createdAt, updatedAt, businessStartedAt,
        )

        private fun normalizeTitle(value: String): String = singleLine(value).also {
            require(it.isNotEmpty() && it.length <= MAX_TITLE_LENGTH) {
                "노트 제목은 1~200자여야 합니다."
            }
        }
    }
}
