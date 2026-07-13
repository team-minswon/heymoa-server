package com.heymoa.transcription.infra.stt.fake

import com.heymoa.transcription.application.StreamingSttEvent
import com.heymoa.transcription.application.dto.AudioFormat
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.types.shouldBeInstanceOf

class FakeStreamingSttClientTest :
    DescribeSpec({
        describe("Fake STT 연결은") {
            it("chunk 수에 따라 고정 partial과 final을 발생시킨다") {
                val client = FakeStreamingSttClient()
                val events = mutableListOf<StreamingSttEvent>()
                val connection = client.open("session", AudioFormat("audio/webm", 48_000, 1), events::add)

                connection.send(byteArrayOf(1))
                connection.send(byteArrayOf(2))

                events[0].shouldBeInstanceOf<StreamingSttEvent.Partial>()
                events[1].shouldBeInstanceOf<StreamingSttEvent.Final>()
            }

            it("테스트가 connection에 partial final failure를 직접 발생시킨다") {
                val client = FakeStreamingSttClient()
                val events = mutableListOf<StreamingSttEvent>()
                client.open("session", AudioFormat("audio/webm", 48_000, 1), events::add)
                val connection = client.connection("session")

                connection.emitPartial("p1", "부분")
                connection.emitFinal("p1", "확정", 0, 100)
                connection.emitFailure("실패", false)

                events.map { it::class.simpleName }.shouldContainExactly("Partial", "Final", "Failure")
            }

            it("finish는 남은 final callback을 마친 뒤 반환한다") {
                val client = FakeStreamingSttClient()
                val order = mutableListOf<String>()
                val connection = client.open("session", AudioFormat("audio/webm", 48_000, 1)) {
                    if (it is StreamingSttEvent.Final) order += "final"
                }
                connection.send(byteArrayOf(1))

                connection.finish()
                order += "finished"

                order.shouldContainExactly("final", "finished")
            }
        }
    })
