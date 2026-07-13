package com.heymoa.transcription.infra.audio.fake

import com.heymoa.transcription.application.dto.AudioFormat
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class FakeAudioArchiveTest :
    DescribeSpec({
        describe("Fake audio archive는") {
            it("chunk 수와 byte 수 및 complete를 기록한다") {
                val archive = FakeAudioArchive()
                val sink = archive.open("session", AudioFormat("audio/webm", 48_000, 1))
                sink.write(byteArrayOf(1, 2))
                sink.write(byteArrayOf(3))
                sink.complete()

                archive.snapshot("session") shouldBe FakeAudioArchive.Snapshot(2, 3, true, false)
            }

            it("abort를 기록한다") {
                val archive = FakeAudioArchive()
                archive.open("session", AudioFormat("audio/webm", 48_000, 1)).abort()

                archive.snapshot("session")?.aborted shouldBe true
            }
        }
    })
