# 현재 장애 대상 수 관측 구현 순서

- 이슈: [APP-881](https://linear.app/minswon/issue/APP-881)
- spec: docs `docs/app-881/current-state-gauges:projects/_미분류/APP-881/spec.md` @ `1f2e1b2`
- APP 브랜치: `feat/app-881/current-state-gauges` ← `dev @ 98870112`
- 병합: 구현 담당은 로컬 검증과 커밋을 전달하고, 주 담당자가 검토 후 서버 PR을 브라우저로 생성·병합한다. web의 로컬 squash 규칙은 서버에 적용하지 않는다.
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 확인 결과 |
|---|---|
| 계약 | Micrometer 지표 및 FAILED 부분 인덱스를 추가하며 REST·STOMP와 저장 행·열은 바꾸지 않는다 |
| 실측 | 실패 횟수가 현재 FAILED 행 수가 아니고 DEGRADED는 업체 갈래의 런타임 상태임을 코드에서 확인했다 |
| 경계 | 발행 poller의 기존 관측, 업체 갈래의 실패·응답·finally와 겹친 부착이 영향을 받는다 |
| 되돌리기 | 관측만 추가하므로 저장 데이터를 되돌릴 필요가 없다 |
| 사용자 결정 | 전체 배정 이슈 완료 요청에 따라 최소 게이지 구현이 승인됐고 원격 작업은 부모가 담당한다 |

## 구현 순서

1. FAILED 종류별 집계 조회와 기존 관측 주기의 스냅샷 게이지를 연결한다. 저장소 IT로 FAILED만 집계하는지 확인한다. 별도 PostgreSQL EXPLAIN 표본에서 전체 순차 조회를 확인했으므로 FAILED(event_type) 부분 인덱스를 추가하고 기동 잠금·실행 시간 상한을 둔다. 운영 행 수나 지연을 표본으로 추정하지 않는다.
2. 업체 갈래에 DEGRADED 소유권 등록·해제를 연결한다. 같은 회의의 중복 부착, 복구, 종료를 지표 테스트와 실제 갈래 테스트로 확인한다.
3. 필수 전체 관문과 독립 `codex exec review --base dev`를 실행하고 주 담당자에게 커밋과 로그를 전달한다. 문서를 먼저 게시하고 서버 PR을 생성·병합한다.

## 마지막 관문

`./gradlew spotlessCheck build --max-workers=2` 및 독립 코드 리뷰. 운영 지표 도착은 배포 후 확인할 항목이고 로컬 검증으로 대신하지 않는다.
