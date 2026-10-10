package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation

/**
 * 에이전트(ai)가 사용자 이름으로 부르는 내부 컨트롤러입니다. 이 클래스의 매핑은 전부 [AgentRead] 나
 * [ApprovedAgentWrite] 를 답니다 — GET 은 읽기, 그 밖은 승인한 쓰기입니다. 빠지면 `AgentApiCoverageTest` 가 빌드를 막습니다.
 *
 * 가드가 읽는 값은 **쿼리 파라미터**입니다. 쓰기는 공개 요청 DTO 를 그대로 받아서 본문에 실을 자리가 없고,
 * 본문 없는 쓰기(삭제·읽음)도 있기 때문입니다. 컨트롤러도 같은 이름의 `@RequestParam` 을 받아 서비스에 넘깁니다.
 *
 * | 무엇 | 파라미터 |
 * |---|---|
 * | 읽기 | `requestedBy`(userId) · `turnId` |
 * | 쓰기 | `approvalId` · `requestedBy`(userId) |
 *
 * 경로마다 판정 대상(`scope`)과 그 값을 담은 경로 변수 이름(`scopeVariable`)을 선언합니다. 가드는 그 대상이 대화의
 * 워크스페이스 안인지와 대화 카드 범위 안인지를 봅니다. `NONE` 이 아니면 경로 변수가 있어야 하고(`WORKSPACE` 는 `workspaceId`),
 * `NONE` 은 비웁니다 — `AgentApiCoverageTest` 가 봅니다. `WORKSPACE` 경로는 카드로 막지 않으므로 프로젝트를 내주는 컨트롤러가
 * `AgentScopeHandler.visibleProjects` 로 결과를 좁힙니다.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class AgentApi

/** 살아 있는 턴의 주인만, 그 턴의 카드 범위 안에서 부르는 읽기입니다. [AgentApiAspect] 가 서비스 전에 봅니다. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class AgentRead(val scope: AgentScopeTarget, val scopeVariable: String = "")

/**
 * 승인한 쓰기입니다. [AgentApiAspect] 가 승인을 보고, 같은 승인으로 다시 오면 서비스를 부르지 않고 첫 응답을 돌려줍니다.
 * 저장한 응답을 그대로 돌려주려고 메서드는 `ResponseEntity` 를 돌려줘야 합니다.
 *
 * 카드 범위는 승인한 턴의 것으로, 워크스페이스는 그 대화의 것으로 봅니다.
 *
 * [perItem] 은 항목마다 따로 반영하는 일괄 쓰기입니다. 승인은 한 번 보고, 실행 기록은 요청 전체가 아니라 항목 인덱스마다
 * 남습니다 — 메서드가 항목을 [AgentWriteRunner.each] 로 돌립니다. 승인 카드 한 장이 일괄 요청 한 번입니다. 범위도 항목마다
 * 봅니다 — 대상 값이 경로가 아니라 항목에 있어 [scopeVariable] 을 비우고, [AgentWriteRunner.each] 가 항목의 값을 받습니다.
 * 경로에 `workspaceId` 가 있으면 가드가 승인과 함께 그것이 대화 워크스페이스인지도 봅니다.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class ApprovedAgentWrite(
    val operation: AgentWriteOperation,
    val scope: AgentScopeTarget,
    val scopeVariable: String = "",
    val perItem: Boolean = false,
)
