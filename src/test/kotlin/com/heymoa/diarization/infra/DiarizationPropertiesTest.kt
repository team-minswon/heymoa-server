package com.heymoa.diarization.infra

import com.heymoa.config.documents
import com.heymoa.shared.infra.DiarizationProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner

/**
 * 공통 문서의 `diarization.*` 를 실제로 바인딩해 본다. 업체 400 은 회의가 끝난 뒤에야 나므로
 * 잘못된 옵션 조합은 기동에서 죽어야 한다.
 */
class DiarizationPropertiesTest :
    DescribeSpec({
        @EnableConfigurationProperties(DiarizationProperties::class)
        class Config

        val common = documents().single { it["spring.config.activate.on-profile"] == null }
            .filterKeys { it.startsWith("diarization.") }
            .map { (key, value) -> "$key=$value" }
            .toTypedArray()

        fun runner(vararg env: String) = ApplicationContextRunner()
            .withUserConfiguration(Config::class.java)
            .withPropertyValues(*common, "app.api.base-url=http://localhost:8080", *env)

        fun optionsOf(vararg env: String): DiarizationProperties.DiarizeOptions {
            var options: DiarizationProperties.DiarizeOptions? = null
            runner(*env).run { options = it.getBean(DiarizationProperties::class.java).pyannote.options }
            return options.shouldNotBeNull()
        }

        fun startupFailureOf(vararg env: String): Throwable? {
            var failure: Throwable? = null
            runner(*env).run { failure = it.startupFailure }
            return failure
        }

        describe("기본값은") {
            it("출력만 늘리는 exclusive·turnLevelConfidence 만 켜고 나머지는 비운다") {
                val options = optionsOf()

                options.model shouldBe "precision-3"
                options.exclusive shouldBe true
                options.turnLevelConfidence shouldBe true
                options.numSpeakers.shouldBeNull()
                options.minSpeakers.shouldBeNull()
                options.maxSpeakers.shouldBeNull()
                options.confidence.shouldBeNull()
                options.vadSensitivity.shouldBeNull()
                options.crosstalkSensitivity.shouldBeNull()
                options.speechProbability.shouldBeNull()
                options.crosstalkProbability.shouldBeNull()
                options.speakerProbability.shouldBeNull()
            }
        }

        describe("환경변수로") {
            it("precision-3 전용 옵션을 켤 수 있다") {
                val options = optionsOf(
                    "PYANNOTE_MODEL=precision-3",
                    "PYANNOTE_VAD_SENSITIVITY=1.5",
                    "PYANNOTE_SPEAKER_PROBABILITY=true",
                    "PYANNOTE_MIN_SPEAKERS=2",
                    "PYANNOTE_MAX_SPEAKERS=4",
                )

                options.model shouldBe "precision-3"
                options.vadSensitivity shouldBe 1.5
                options.speakerProbability shouldBe true
                options.minSpeakers shouldBe 2
                options.maxSpeakers shouldBe 4
            }

            it("켜 둔 기본값을 끌 수 있다") {
                optionsOf("PYANNOTE_EXCLUSIVE=false").exclusive shouldBe false
            }
        }

        describe("회의별 화자 상한은") {
            it("참여자가 한 명 이상이면 그 수를 상한으로 싣는다") {
                optionsOf().forMeeting(1).maxSpeakers shouldBe 1
                optionsOf().forMeeting(3).maxSpeakers shouldBe 3
            }

            it("참여자가 없거나 수를 모르면 싣지 않는다") {
                optionsOf().forMeeting(0).maxSpeakers.shouldBeNull()
                optionsOf().forMeeting(null).maxSpeakers.shouldBeNull()
            }

            it("환경변수로 화자 수를 줬으면 회의별 값이 이기지 못한다") {
                optionsOf("PYANNOTE_NUM_SPEAKERS=4").forMeeting(1).maxSpeakers.shouldBeNull()
                optionsOf("PYANNOTE_MAX_SPEAKERS=6").forMeeting(1).maxSpeakers shouldBe 6
            }
        }

        describe("조립 동시 수는") {
            fun concurrencyOf(vararg env: String): Int {
                var value = 0
                runner(*env).run { value = it.getBean(DiarizationProperties::class.java).assembleConcurrency }
                return value
            }

            it("서버당 2건이 기본이다") {
                concurrencyOf() shouldBe 2
            }

            it("1..4 를 벗어나면 기동에서 실패한다 — 조립은 ffmpeg 라 API 와 CPU 를 나눈다") {
                startupFailureOf("diarization.assemble-concurrency=0").shouldNotBeNull()
                startupFailureOf("diarization.assemble-concurrency=5").shouldNotBeNull()
            }

            // lease 가 인코딩 상한보다 짧으면 멀쩡히 인코딩하는 잡을 남이 다시 집어 둘이 조립·제출한다
            it("lease 가 인코딩 상한보다 짧으면 기동에서 실패한다") {
                startupFailureOf("diarization.lease-duration=PT5M").shouldNotBeNull()
                startupFailureOf().shouldBeNull()
            }
        }

        describe("업체가 거절하는 조합은 기동에서 실패한다") {
            it("precision-3 전용 옵션을 다른 모델에 준다") {
                startupFailureOf("PYANNOTE_MODEL=precision-2", "PYANNOTE_VAD_SENSITIVITY=1").shouldNotBeNull()
                startupFailureOf("PYANNOTE_MODEL=precision-2", "PYANNOTE_SPEECH_PROBABILITY=true").shouldNotBeNull()
            }

            it("confidence 를 precision-3 에 준다") {
                startupFailureOf("PYANNOTE_MODEL=precision-3", "PYANNOTE_CONFIDENCE=true").shouldNotBeNull()
            }

            it("numSpeakers 와 min·max 를 같이 준다") {
                startupFailureOf("PYANNOTE_NUM_SPEAKERS=3", "PYANNOTE_MIN_SPEAKERS=2").shouldNotBeNull()
            }

            it("min 이 max 보다 크다") {
                startupFailureOf("PYANNOTE_MIN_SPEAKERS=5", "PYANNOTE_MAX_SPEAKERS=2").shouldNotBeNull()
            }

            it("민감도가 -5..5 를 벗어난다") {
                startupFailureOf("PYANNOTE_MODEL=precision-3", "PYANNOTE_CROSSTALK_SENSITIVITY=6").shouldNotBeNull()
            }

            it("모르는 모델이다") {
                startupFailureOf("PYANNOTE_MODEL=precision-9").shouldNotBeNull()
            }
        }
    })
