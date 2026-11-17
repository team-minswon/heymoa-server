package com.heymoa.shared.application.event

/** ALB 가 이 태스크를 draining 으로 돌린 것을 실제로 봤을 때만 납니다. 추정으로 먼저 닫으면 다시 붙는 연결이 아직 이 태스크로 와서 튕깁니다. */
object LoadBalancerDrainingEvent
