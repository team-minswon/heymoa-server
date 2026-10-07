package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation

/**
 * 에이전트(ai)가 사용자 이름으로 부르는 내부 컨트롤러. 이 클래스의 매핑은 전부 [AgentRead] 나
 * [ApprovedAgentWrite] 를 단다 — GET 은 읽기, 그 밖은 승인한 쓰기다. 빠지면 `AgentApiCoverageTest` 가 빌드를 막는다.
 *
 * 가드가 읽는 값은 **쿼리 파라미터**다. 쓰기는 공개 요청 DTO 를 그대로 받아서 본문에 실을 자리가 없고,
 * 본문 없는 쓰기(삭제·읽음)도 있기 때문이다. 컨트롤러도 같은 이름의 `@RequestParam` 을 받아 서비스에 넘긴다.
 *
 * | 무엇 | 파라미터 |
 * |---|---|
 * | 읽기 | `requestedBy`(userId) · `turnId` |
 * | 쓰기 | `approvalId` · `requestedBy`(userId) |
 *
 * 경로마다 대화 카드 범위의 판정 대상(`scope`)과 그 값을 담은 경로 변수 이름(`scopeVariable`)을 선언한다. 대상이
 * `NOTE`·`PROJECT`·`TASK` 면 경로 변수가 있어야 하고, `WORKSPACE`·`NONE` 이면 비운다 — 둘 다 `AgentApiCoverageTest` 가 본다.
 * `WORKSPACE` 경로는 가드가 막지 않으므로 컨트롤러가 `AgentScopeHandler.visibleProjects` 로 결과를 좁힌다.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class AgentApi

/** 살아 있는 턴의 주인만, 그 턴의 카드 범위 안에서 부르는 읽기. [AgentApiAspect] 가 서비스 전에 본다. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class AgentRead(val scope: AgentScopeTarget, val scopeVariable: String = "")

/**
 * 승인한 쓰기. [AgentApiAspect] 가 승인을 보고, 같은 승인으로 다시 오면 서비스를 부르지 않고 첫 응답을 돌려준다.
 * 저장한 응답을 그대로 돌려주려고 메서드는 `ResponseEntity` 를 돌려줘야 한다.
 *
 * 카드 범위는 승인한 턴의 것으로 본다.
 *
 * [perItem] 은 항목마다 따로 반영하는 일괄 쓰기다. 승인은 한 번 보고, 실행 기록은 요청 전체가 아니라 항목 인덱스마다
 * 남는다 — 메서드가 항목을 [AgentWriteRunner.each] 로 돌린다. 승인 카드 한 장이 일괄 요청 한 번이다. 범위도 항목마다 본다
 * — 대상 값이 경로가 아니라 항목에 있어 [scopeVariable] 을 비우고, [AgentWriteRunner.each] 가 항목의 값을 받는다.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class ApprovedAgentWrite(
    val operation: AgentWriteOperation,
    val scope: AgentScopeTarget,
    val scopeVariable: String = "",
    val perItem: Boolean = false,
)
