package com.heymoa.support.acceptance

import com.heymoa.common.presentation.api.security.InternalTokenAuthenticationFilter.Companion.INTERNAL_TOKEN_HEADER
import com.heymoa.support.mockserver.MockServers
import com.heymoa.user.domain.User
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * 회의 종료와 분석에 관한 인수 테스트 단계.
 *
 * 이 흐름만 **바깥 두 방향**을 함께 탄다 — 나가는 heymoa-ai 호출([MockServers.ai])과 들어오는
 * 콜백(`/internal/...`, 쿠키가 아니라 내부 토큰으로 인증)이다. 그래서 여기가 mock 서버를 직접 만진다.
 */
@Component
class AnalysisSteps(private val auth: AcceptanceAuth, @param:Value("\${internal-api.token}") private val 내부토큰: String) {
    // ── 준비 ──────────────────────────────────────────────

    /** heymoa-ai가 분석을 접수했다고 답하게 만든다. */
    fun ai가_접수한다(분석ID: String) {
        MockServers.ai.enqueue(
            MockResponse()
                .setResponseCode(202)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"analysisId":"$분석ID","status":"ACCEPTED"}"""),
        )
    }

    /** heymoa-ai가 되돌릴 수 없는 400을 답하게 만든다. */
    fun ai가_거절한다(코드: String, 메시지: String) {
        MockServers.ai.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"code":"$코드","message":"$메시지"}"""),
        )
    }

    // ── 실행 ──────────────────────────────────────────────

    /** 회의를 종료하고 만들어진 분석 ID를 돌려준다. 응답은 202다 — 접수만 하고 결과는 콜백으로 온다. */
    fun 회의를_종료한다(사용자: User, 노트ID: String): String = auth.로그인한(사용자)
        .post("/v1/notes/$노트ID/meeting-end")
        .then()
        .statusCode(202)
        .extract()
        .path("data.analysisId")

    /**
     * 202가 돌아온 뒤 디스패치가 끝나기를 기다린다. 회의 종료 응답은 heymoa-ai 왕복을 기다리지
     * 않으므로(전용 executor로 넘긴다) 나간 요청과 그 결과로 바뀐 잡 상태를 단언하기 전에 필요하다.
     *
     * **executor의 큐와 `activeCount`로는 못 기다린다.** core worker에 첫 작업이 직접 전달되면
     * 큐는 처음부터 비어 있고, worker가 `runWorker`에서 락을 잡기 전에는 `activeCount`도 0이라
     * 디스패치가 시작하기도 전에 통과한다. 그래서 executor 내부가 아니라 **결과**를 본다 —
     * 잡 상태가 PENDING을 벗어나는 것이 디스패치가 끝났다는 유일하게 확실한 신호다.
     */
    fun 디스패치가_끝나기를_기다린다(사용자: User, 노트ID: String) {
        val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (System.nanoTime() < deadline) {
            val 상태 = 최신_분석을_조회한다(사용자, 노트ID).extract().path<String>("data.status")
            if (상태 != "PENDING") return
            Thread.sleep(20)
        }
        throw AssertionError("5초 안에 분석 디스패치가 끝나지 않았습니다 — 잡이 PENDING에 머물렀습니다")
    }

    /** heymoa-ai가 결과를 돌려준다. 쿠키가 아니라 내부 토큰으로 인증한다. */
    // 개요와 결정에만 근거를 단다. 액션 아이템은 근거 없이 보내는데, 그것이 버려지지 않고
    // 남는 것이 정상이기 때문이다(S-022).
    fun ai가_결과를_보낸다(분석ID: String, 개요: String, 액션아이템: String, 결정: String, 근거세그먼트ID: String): ValidatableResponse =
        given()
            .header(INTERNAL_TOKEN_HEADER, 내부토큰)
            .body(
                mapOf(
                    "status" to "SUCCEEDED",
                    "analysisId" to 분석ID,
                    "sections" to listOf(
                        mapOf(
                            "kind" to "OVERVIEW",
                            "items" to listOf(mapOf("content" to 개요, "evidence" to listOf(근거세그먼트ID))),
                        ),
                        mapOf(
                            "kind" to "ACTION_ITEM",
                            "items" to listOf(mapOf("content" to 액션아이템, "evidence" to emptyList<String>())),
                        ),
                        mapOf(
                            "kind" to "DECISION",
                            "items" to listOf(mapOf("content" to 결정, "evidence" to listOf(근거세그먼트ID))),
                        ),
                    ),
                ),
            )
            .post("/internal/v1/callbacks/analyses/$분석ID")
            .then()

    // ── 확인 ──────────────────────────────────────────────

    /** heymoa-ai에 실제로 도착한 요청. 응답만 `enqueue`하고 넘어가면 본문 유실을 못 본다. */
    fun ai가_받은_요청(): RecordedRequest = MockServers.ai.takeRequest()

    fun 최신_분석을_조회한다(사용자: User, 노트ID: String): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/notes/$노트ID/analyses/latest")
        .then()
}
