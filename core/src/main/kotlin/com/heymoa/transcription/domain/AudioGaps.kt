package com.heymoa.transcription.domain

import java.time.Duration
import java.time.Instant

object AudioGaps {
    enum class Kind { PAUSE, CAPTURE, UPLOAD }

    data class Gap(
        val gapId: String,
        val kind: Kind,
        val startedAtMs: Long,
        val endedAtMs: Long,
        val startedAt: Instant,
        val endedAt: Instant?,
    )

    data class SessionView(
        val sessionId: String,
        val noteOffsetMs: Long,
        val sampleRate: Int,
        val anchorAt: Instant,
        val endedAt: Instant?,
        val objects: List<ObjectView>,
        val lostUntilMs: Long? = null,
        val recordedOriginSamples: Long? = null,
    ) {
        /** 0 이 아닙니다 — AudioWorklet 의 `currentFrame` 은 컨텍스트가 만들어진 뒤로 계속 올라 첫 조각이 이미 큰 수를 싣고 옵니다. */
        val captureOriginSamples: Long? get() = recordedOriginSamples ?: objects.firstOrNull()?.captureStartSamples
    }

    data class ObjectView(
        val captureStartSamples: Long,
        val captureEndSamples: Long,
        val firstChunkSeq: Int,
        val lastChunkSeq: Int,
    )

    fun derive(sessions: List<SessionView>): List<Gap> {
        val gaps = mutableListOf<Gap>()
        sessions.forEachIndexed { index, session ->
            if (index > 0) pauseGap(sessions[index - 1], session)?.let(gaps::add)
            gaps += captureGaps(session)
            lostTail(session)?.let(gaps::add)
        }
        return gaps.sortedWith(compareBy({ it.startedAtMs }, { it.gapId }))
    }

    private fun pauseGap(previous: SessionView, current: SessionView): Gap? {
        val endedAt = previous.endedAt ?: return null
        if (!current.anchorAt.isAfter(endedAt)) return null
        return Gap(
            gapId = gapId(Kind.PAUSE, current.sessionId, current.noteOffsetMs),
            kind = Kind.PAUSE,
            startedAtMs = current.noteOffsetMs,
            endedAtMs = current.noteOffsetMs,
            startedAt = endedAt,
            endedAt = current.anchorAt,
        )
    }

    private fun captureGaps(session: SessionView): List<Gap> {
        val origin = session.captureOriginSamples ?: return emptyList()
        return session.objects.zipWithNext().mapNotNull { (previous, next) ->
            val gapSamples = next.captureStartSamples - previous.captureEndSamples
            if (gapSamples <= 0) return@mapNotNull null
            val kind = if (next.firstChunkSeq > previous.lastChunkSeq + 1) Kind.UPLOAD else Kind.CAPTURE
            val startSamples = (previous.captureEndSamples - origin).coerceAtLeast(0)
            val endSamples = (next.captureStartSamples - origin).coerceAtLeast(0)
            if (endSamples == startSamples) return@mapNotNull null
            Gap(
                gapId = gapId(kind, session.sessionId, startSamples),
                kind = kind,
                startedAtMs = MeetingAxis.toMeetingMs(startSamples, session.sampleRate, session.noteOffsetMs),
                endedAtMs = MeetingAxis.toMeetingMs(endSamples, session.sampleRate, session.noteOffsetMs),
                startedAt = session.anchorAt.plus(elapsed(startSamples, session.sampleRate)),
                endedAt = session.anchorAt.plus(elapsed(endSamples, session.sampleRate)),
            )
        }
    }

    private fun lostTail(session: SessionView): Gap? {
        val lostUntilMs = session.lostUntilMs ?: return null
        val origin = session.captureOriginSamples
        val startSamples = session.objects.maxOfOrNull { it.captureEndSamples }
            ?.let { (it - (origin ?: it)).coerceAtLeast(0) }
            ?: 0
        val startedAtMs = MeetingAxis.toMeetingMs(startSamples, session.sampleRate, session.noteOffsetMs)
        if (lostUntilMs <= startedAtMs) return null
        return Gap(
            gapId = gapId(Kind.UPLOAD, session.sessionId, startSamples),
            kind = Kind.UPLOAD,
            startedAtMs = startedAtMs,
            endedAtMs = lostUntilMs,
            startedAt = session.anchorAt.plus(elapsed(startSamples, session.sampleRate)),
            endedAt = session.anchorAt.plusMillis(lostUntilMs - session.noteOffsetMs),
        )
    }

    private fun elapsed(samples: Long, sampleRate: Int): Duration =
        Duration.ofNanos(samples * 1_000_000_000L / sampleRate)

    private fun gapId(kind: Kind, sessionId: String, startSamples: Long): String =
        "${kind.name.lowercase().first()}-$sessionId-$startSamples"
}
