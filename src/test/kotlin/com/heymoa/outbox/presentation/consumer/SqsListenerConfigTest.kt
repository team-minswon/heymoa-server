package com.heymoa.outbox.presentation.consumer

import io.awspring.cloud.sqs.annotation.SqsListener
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.ints.shouldBeLessThanOrEqual

/**
 * ★ **검사는 SQS 리스너를 안 띄운다.** `DirectMessageProducerConfig` 가 큐를 대체하므로 리스너
 * 컨테이너가 조립되지 않고, 그래서 **컨테이너 조립 시점에만 터지는 설정 오류를 스위트 전체가
 * 못 본다.** 실제로 그렇게 새어 나가 운영 기동이 실패했다 (APP-671).
 *
 * ```
 * maxMessagesPerPoll should be less than or equal to maxConcurrentMessages.
 * Values provided: 10 and 2 respectively
 * ```
 *
 * 한쪽(`maxConcurrentMessages`)만 내리고 짝을 안 내렸는데, 1,698건이 전부 초록이었다.
 *
 * 그래서 프레임워크가 강제하는 **관계**를 여기서 본다. 값을 되읽는 거울이 아니다 — 한쪽만
 * 바꾸면 빨개진다. 기본값도 같이 본다: 애노테이션에 안 적으면 `maxMessagesPerPoll` 은 10 이고,
 * 동시성을 그보다 낮게 적는 순간 어긋난다.
 *
 * SQS 를 실제로 띄우는 검사는 안 만든다. LocalStack 을 들이는 값이 이 불변식 하나보다 크다.
 */
class SqsListenerConfigTest :
    DescribeSpec({
        /** 애노테이션에 안 적었을 때 Spring Cloud AWS 가 쓰는 값. */
        val defaultMaxMessagesPerPoll = 10
        val defaultMaxConcurrentMessages = 10

        val listeners = SqsMessageListener::class.java.declaredMethods
            .mapNotNull { method -> method.getAnnotation(SqsListener::class.java)?.let { method.name to it } }

        describe("SQS 리스너는") {
            it("하나 이상 있다 — 훑기가 조용히 0건이면 이 검사는 아무것도 안 지킨다") {
                listeners.shouldNotBeEmpty()
            }

            listeners.forEach { (name, listener) ->
                it("★ $name 의 maxMessagesPerPoll 이 maxConcurrentMessages 이하다 — 어기면 기동이 실패한다") {
                    val perPoll = listener.maxMessagesPerPoll.toIntOrNull() ?: defaultMaxMessagesPerPoll
                    val concurrent = listener.maxConcurrentMessages.toIntOrNull() ?: defaultMaxConcurrentMessages

                    withClue("maxMessagesPerPoll=$perPoll, maxConcurrentMessages=$concurrent") {
                        perPoll shouldBeLessThanOrEqual concurrent
                    }
                }
            }
        }
    })
