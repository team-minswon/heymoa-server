package com.heymoa.transcription.domain

import java.time.Duration
import java.time.Instant

/**
 * 소리가 빈 구간을 **유도한다** (APP-416).
 *
 * **표가 없다.** 셋 다 세션과 오브젝트에서 나온다 — 저장하면 두 곳이 갈리고, 갈리면 어느 쪽이
 * 맞는지 아무도 모른다.
 *
 * **예외는 전사 공백 하나다**([TranscriptGap], D-15). 소리는 있는데 글자가 빈 자리는 침묵과 구분되지 않아
 * 오브젝트에서도 발화에서도 유도할 수 없으므로 그것만 표로 남긴다.
 *
 * ```
 * PAUSE    세션 사이                       회의 축에서 제외라 점이다
 * CAPTURE  chunk_seq 는 이어지는데 위치가 뛰었다   브라우저가 소리를 못 잡았다
 * UPLOAD   chunk_seq 에 구멍이 있다           서버까지 못 왔다
 *          끊겨 버려진 세션의 꼬리               마지막 소리 뒤 리스가 식을 때까지 (D-25)
 * ```
 *
 * **겹침을 허용한다.** 캡처가 끊기면 업로드도 끊긴다 — 서버가 미리 합치면 어느 원인이었는지가
 * 사라진다. 합치는 것은 화면의 몫이다.
 */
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
        /** 회의 축 원점의 실제 시각. */
        val anchorAt: Instant,
        val endedAt: Instant?,
        /** 캡처 순서로. 비어 있으면 이 세션은 소리를 안 남겼다. */
        val objects: List<ObjectView>,
        /** 끊겨 버려진 세션이 회의 축에서 끝나는 자리. 마지막 소리부터 여기까지가 잃은 구간이다. 아니면 null. */
        val lostUntilMs: Long? = null,
        /** 세션에 적힌 원점. APP-693 전 세션은 null 이라 첫 오브젝트에서 유도한다. */
        val recordedOriginSamples: Long? = null,
    ) {
        /**
         * 캡처 축의 원점. **0 이 아니다** — AudioWorklet 의 `currentFrame` 은 컨텍스트가 만들어진
         * 뒤로 계속 오르는 값이라 첫 조각이 이미 큰 수를 싣고 온다.
         */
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

    /**
     * 중지는 **회의 축에서 점**이다. 앞뒤 발화가 같은 좌표를 갖는다 — 오타가 아니라 「제외」의
     * 뜻이다. 벽시계로는 길이가 있으므로 그쪽만 구간으로 남긴다.
     */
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
            // 번호가 유실 판정의 **유일한** 근거다. 이어져 있는데 위치가 뛰었다면 브라우저가
            // 소리를 못 잡은 것이고, 번호에 구멍이 있다면 그 조각이 서버까지 못 온 것이다.
            val kind = if (next.firstChunkSeq > previous.lastChunkSeq + 1) Kind.UPLOAD else Kind.CAPTURE
            val startSamples = (previous.captureEndSamples - origin).coerceAtLeast(0)
            val endSamples = (next.captureStartSamples - origin).coerceAtLeast(0)
            // 적힌 원점보다 앞 공백은 회의 축에서 점이다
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

    /** 번호로는 안 보인다 — 끊긴 뒤의 조각은 오지 않았다. 그래서 세션이 버려진 자리에서 유도한다. */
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

    /**
     * **저장된 행이 없으므로 유도한 구간에서 결정적으로 만든다.** 같은 회의를 두 번 조회하면
     * 같은 값이어야 화면의 key 가 안 흔들린다.
     *
     * TSID 가 아니라 13자 제약을 안 건다. 해시도 안 쓴다 — 사람이 읽을 수 있는 편이 낫고,
     * 결정적이기만 하면 되는 값에 해시를 씌우면 로그에서 되짚을 수 없게 된다.
     */
    private fun gapId(kind: Kind, sessionId: String, startSamples: Long): String =
        "${kind.name.lowercase().first()}-$sessionId-$startSamples"
}
