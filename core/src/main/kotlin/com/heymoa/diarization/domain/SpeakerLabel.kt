package com.heymoa.diarization.domain

/**
 * 업체가 준 익명 딱지를 **사람이 부를 이름**으로 바꾼다 (APP-421).
 *
 * pyannote 는 사람을 알아보지 못하고 목소리가 몇 종류인지만 가른다. 그래서 결과에
 * `SPEAKER_00` 이 붙어 오는데(https://docs.pyannote.ai/api-reference/get-job), 그대로 쓰면 화면이 「화자 00」이 된다 — 읽히긴 하지만
 * **사람을 가리키는 이름치고는 기계가 뱉은 티가 난다.**
 *
 * 그래서 순번을 글자로 옮긴다. `00 → A`, `01 → B`. 26 을 넘으면 자릿수를 늘린다
 * (`26 → AA`) — 표 열 이름과 같은 방식이라 처음 보는 사람도 순서를 짐작한다.
 *
 * **글자로 오면 그대로 둔다.** 업체가 처음부터 `A`·`B` 를 줄 수도 있고, 그때 한 번 더
 * 옮기면 `A` 가 다른 것이 된다.
 */
object SpeakerLabel {
    /** 열 길이가 8 자다. 넘길 일이 없지만 넘으면 자른다. */
    const val MAX_LENGTH = 8

    /** 지정 API 가 받는 라벨 모양입니다. [of] 가 남기는 글자와 [MAX_LENGTH] 를 그대로 옮겼습니다. */
    const val PATTERN = "^[A-Z0-9]{1,$MAX_LENGTH}$"

    private const val ALPHABET = 26

    fun of(raw: String): String {
        val tail = raw.substringAfterLast('_').trim().ifBlank { raw.trim() }
        val index = tail.toIntOrNull()
        if (index != null && index >= 0) return letters(index)
        // **저장한 라벨은 지정 API 가 받을 수 있어야 한다.** 경로 변수라 허용 문자가 좁고,
        // 그것을 벗어나면 「분리는 됐는데 이름은 못 다는」 화자가 생긴다 — 실제로 한 번
        // 그랬다. 모르는 모양이 와도 여기서 받아낼 수 있는 글자만 남긴다
        val safe = tail.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
        // 남는 것이 없으면 **원래 값을 그대로 둔다.** 빈 것을 한 값으로 몰면 서로 다른 화자
        // 둘이 한 사람으로 합쳐지는데, 못 가리키는 것보다 그쪽이 나쁘다
        return safe.ifEmpty { tail.uppercase() }.take(MAX_LENGTH)
    }

    /**
     * 0 부터 세는 순번을 `A`·`B`… `Z`·`AA` 로. **0 이 `A` 라** 표 열 이름(1 이 `A`)과
     * 한 칸 다르고, 그것이 맞다 — 업체가 0 부터 센다.
     */
    private fun letters(index: Int): String {
        val out = StringBuilder()
        var remaining = index
        while (true) {
            out.append('A' + remaining % ALPHABET)
            remaining = remaining / ALPHABET - 1
            if (remaining < 0) break
        }
        return out.reverse().toString().take(MAX_LENGTH)
    }
}
