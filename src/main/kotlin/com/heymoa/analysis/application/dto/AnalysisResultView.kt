package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingItemKind

/**
 * 분석 잡 1건과 그 항목·근거.
 *
 * **`@QueryProjection` 생성자 프로젝션으로는 중첩 리스트를 못 만든다.** 그래서 이 타입에는
 * `@QueryProjection`이 없고 DAO가 [AnalysisJobRow] + [MeetingItemRow] 두 쿼리를 조립한다.
 *
 * [sections]는 SUCCEEDED일 때만 채워지고, 항상 [MeetingItemKind] 선언 순서
 * (`OVERVIEW → ACTION_ITEM → DECISION`)로 세 개가 다 들어간다 — 뽑을 것이 없었던 섹션은
 * `items`가 빈 배열이다. 웹이 순서를 다시 세우지 않게 하기 위해서다.
 */
data class AnalysisResultView(
    val analysisId: String,
    val noteId: String,
    val status: AnalysisJobStatus,
    val sections: List<Section>,
    val errorCode: String?,
    val errorMessage: String?,
    /**
     * **지금 보이는 요약보다 나중에 시도된 잡** — 진행 중이거나 실패한 재요약 (APP-421).
     *
     * 요약은 언제나 **마지막 성공본 하나**만 보인다. 재요약을 걸어도 화면의 요약은 그대로
     * 있고, 이 값이 그 위에 「다시 만드는 중」·「다시 만들지 못했습니다」 한 줄을 만든다.
     *
     * 예전에는 `GET analyses/latest` 가 상태와 무관하게 가장 최근 잡을 집었다. 그래서 [다시
     * 만들기]를 누르는 순간 **멀쩡했던 요약이 화면에서 사라졌다** — 행은 DB 에 그대로 있는데
     * 꺼낼 길이 없었고, 같은 순간 챗봇은 성공본을 계속 읽어 **화면과 챗봇이 서로 다른 것을
     * 봤다.**
     *
     * **내용(`sections`)은 안 싣는다.** 실을 것이 없기 때문이다 — 진행 중이면 아직 없고,
     * 실패했으면 영영 없다.
     */
    val retry: Retry? = null,
) {
    /**
     * 지금 분석이 **돌고 있나.** 조회가 안 는다 — 이미 손에 있는 두 값의 비교다.
     *
     * **돌고 있음이 두 자리에 있다.** 성공본이 있으면 [retry] 쪽이고, 첫 분석이면 이 뷰
     * 자신의 [status] 다. 화면이 그 둘을 매번 다시 가르면 한쪽을 빠뜨린다 — 실제로 화면이
     * 다음 상태를 추측해 캐시에 쓰고 폴링이 따라오기를 기다렸다.
     *
     * **`analyses/flow` 에 붙이지 않는다.** 흐름 상태는 회의가 주어이고 이 값은 요약 잡이
     * 주어라 뜻이 다르다. 게다가 flow 는 우선순위 사슬이라 합치면 조회 둘을 더 흡수한다.
     */
    val analysisRunning: Boolean
        get() = (retry?.status ?: status) in RUNNING_STATUSES

    /** 상태는 `PENDING`·`RUNNING`·`FAILED` 셋뿐이다 — 성공했으면 그것이 보이는 요약이 된다. */
    data class Retry(
        val analysisId: String,
        val status: AnalysisJobStatus,
        val errorCode: String?,
        val errorMessage: String?,
    )

    data class Section(val kind: MeetingItemKind, val items: List<Item>)

    data class Item(val itemId: String, val content: String, val evidence: List<Evidence>)

    /** `text`·`startedAtMs`는 `transcript_segments` join 결과다. 저장된 사본이 아니다. */
    data class Evidence(val segmentId: String, val text: String, val startedAtMs: Long)

    companion object {
        private val RUNNING_STATUSES = setOf(AnalysisJobStatus.PENDING, AnalysisJobStatus.RUNNING)
    }
}
