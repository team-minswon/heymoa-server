package com.heymoa.diarization.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/**
 * 업체가 주는 것은 익명 딱지이고, 사람이 보는 것은 이름이다. 그 사이를 잇는 규칙 하나.
 */
class SpeakerLabelTest :
    DescribeSpec({
        describe("업체 딱지를 이름으로 바꾸면") {
            it("순번을 글자로 옮긴다 - 0 이 A 다") {
                SpeakerLabel.of("SPEAKER_00") shouldBe "A"
                SpeakerLabel.of("SPEAKER_01") shouldBe "B"
            }

            // 자리를 안 채운 형태로 와도 같은 답이어야 한다. 업체 판이 바뀌면 여기가 흔들린다
            it("자릿수를 안 맞춰 와도 같게 옮긴다") {
                SpeakerLabel.of("SPEAKER_1") shouldBe "B"
            }

            it("스물여섯을 넘으면 자릿수를 늘린다") {
                SpeakerLabel.of("SPEAKER_25") shouldBe "Z"
                SpeakerLabel.of("SPEAKER_26") shouldBe "AA"
                SpeakerLabel.of("SPEAKER_27") shouldBe "AB"
                SpeakerLabel.of("SPEAKER_52") shouldBe "BA"
            }

            // 업체가 처음부터 글자를 줄 수도 있다. 한 번 더 옮기면 A 가 다른 것이 된다
            it("이미 글자면 그대로 둔다") {
                SpeakerLabel.of("A") shouldBe "A"
                SpeakerLabel.of("SPEAKER_B") shouldBe "B"
            }

            it("소문자로 와도 대문자로 맞춘다") {
                SpeakerLabel.of("speaker_2") shouldBe "C"
                SpeakerLabel.of("spk_x") shouldBe "X"
            }

            /*
             * 모르는 모양이 와도 **지정 API 가 받을 수 있는 글자**만 남긴다. 경로 변수라
             * 허용 문자가 좁고, 벗어나면 「분리는 됐는데 이름은 못 다는」 화자가 생긴다.
             */
            it("모르는 모양에서는 받아낼 수 있는 글자만 남긴다") {
                SpeakerLabel.of("VOICE-7") shouldBe "VOICE7"
                SpeakerLabel.of("SPEAKER_말하는사람") shouldBe "말하는사람"
            }

            it("받아낼 글자가 없는 서로 다른 화자를 한 라벨로 합치지 않는다") {
                SpeakerLabel.of("화자-가") shouldNotBe SpeakerLabel.of("화자-나")
            }
        }
    })
