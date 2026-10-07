package com.heymoa.shared.application.event

/**
 * ALB 가 이 태스크를 draining 으로 돌린 것을 실제로 봤다. 조회 실패나 시한 넘김으로는 나지 않는다 — 그때 먼저 닫으면
 * 다시 붙는 연결이 아직 이 태스크로 와서 튕긴다. 한 태스크 수명에 한 번 난다.
 */
object LoadBalancerDrainingEvent
