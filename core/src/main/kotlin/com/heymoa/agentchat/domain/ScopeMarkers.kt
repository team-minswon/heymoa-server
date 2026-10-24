package com.heymoa.agentchat.domain

/**
 * 본문에 실리는 범위 마커 표기. `@[제목](noteId:0HZX2K7M9Q4AF)` 모양이다.
 *
 * 스키마가 이 표기를 강제하지 않는다 — 마커 없는 문장도 유효하고(옛 메시지가 그렇다),
 * 범위의 원본은 언제나 `noteIds`·`projectIds` 배열이다. 그래서 사용자가 본문을 어떻게
 * 편집해도 계약이 안 깨진다.
 *
 * 서버가 이 표기를 아는 자리는 딱 하나, 대화 제목이다. 첫 질문이 제목이 되는데 마커가 그대로 보이면 목록이 읽히지 않고,
 * 이름으로 풀면 제목이 회의록 이름으로 채워진다. 그래서 뺀다(APP-1431).
 */
object ScopeMarkers {
    /**
     * `\]`로 이스케이프한 대괄호를 제목 안에 허용한다. id는 13자 TSID 모양만 받는다 —
     * 넓게 잡으면 사용자가 손으로 쓴 `@[...](...)`까지 마커로 오인해 본문을 고친다.
     */
    private val MARKER = Regex("""@\[((?:[^\]\\]|\\.)*)\]\((?:noteId|projectId):[0-9A-HJKMNP-TV-Z]{13}\)""")

    /** 마커를 통째로 공백 하나로 바꾼다. 마커가 아닌 것은 한 글자도 안 건드린다. 남는 공백 정리는 부르는 쪽이 한다. */
    fun strip(content: String): String = MARKER.replace(content, " ")
}
