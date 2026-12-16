## Related Issue

<!--
Linear 이슈 링크를 적어주세요. 이 레포는 GitHub 이슈를 쓰지 않습니다.
부모 이슈나 선행 PR이 있으면 같이 적어주세요.

예: - [APP-123](https://linear.app/minswon/issue/APP-123/...) (부모: APP-100, 선행: #99 병합됨)
-->

- 

## Summary

<!--
변경을 1-5개 bullet로 요약해주세요.
복잡한 흐름, 의존 관계, 상태 전이가 있다면 Mermaid 다이어그램 사용을 권장합니다.

예시:
```mermaid
flowchart TD
    A["요청 수신"] --> B["인증/인가"]
    B --> C["도메인 처리"]
    C --> D["응답 반환"]
```
-->

## Verification

<!--
실행한 검증만 체크해주세요.
실패했다가 수정한 명령이 있다면 같이 적어주세요.
-->

- [ ] `./gradlew spotlessCheck`
- [ ] `./gradlew build`
- [ ] REST 계약을 건드렸으면 `./gradlew clean openapi3` — 경로 수: 　개
- [ ] WebSocket 계약을 건드렸으면 `npx --yes @asyncapi/cli validate asyncapi.yml` (CI에 없습니다)
- [ ] 수동 검증:

## Impact

<!-- 해당 없으면 `없음`으로 적어주세요. -->

- API:
- DB / 마이그레이션: <!-- 기존 행의 값을 덮었다면 되돌릴 방법을 적어주세요 -->
<!-- 옛 컬럼·테이블을 지우는 2차 배포면 「마이그레이션 2차 배포: 근거」 한 줄을 주석 밖에 적습니다(harness/rules/data-migration.md) -->
- 설정 / 배포: <!-- deploy/ 검사는 일부 설정만 봅니다. 배포 후 무엇을 보고 확인하나요 -->
- 모니터링 / 로그 / 메트릭:
- 계약 미러: <!-- docs SHA / web SHA. 계약 무변경이면 `없음` -->


## Checklist

- [ ] PR 범위가 issue의 scope와 일치합니다.
- [ ] 필요한 테스트, 문서, 설정, 마이그레이션을 함께 반영했습니다.
- [ ] secret, token, 개인정보가 포함되지 않았습니다.
- [ ] (사용자가 codex 리뷰를 요청한 경우) `codex exec review --base dev`를 돌리고 P1·P2를 처리했습니다.

## Notes

<!--
리뷰어가 판단해야 할 설계 선택, 트레이드오프, 아직 애매한 부분을 적어주세요.
agent가 작성한 PR이라면 확인한 사실과 추정한 내용을 구분해주세요.
-->

-
