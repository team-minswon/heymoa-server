# APP-903 데스크톱 로그인 시작 요청이 제한 없이 DB에 쌓입니다

- 이슈: [APP-903](https://linear.app/minswon/issue/APP-903)
- spec: docs `docs/app-903/desktop-login-admission:projects/PRO-55-데스크톱-회의-사운드-캡처/spec/APP-903/spec.md` @ `f5bfa52`
- 프로젝트 브랜치: 기존 `pro-55/desktop-audio`, 이번 보완은 최신 `dev`를 직접 기준으로 삼습니다.
- APP 브랜치: `fix/app-903/desktop-login-admission` ← `dev`
- 병합: 서버 APP PR을 `dev`에 squash합니다. 부모 작업과 통합 순서를 확인한 뒤 진행합니다.
- 검증: `./gradlew spotlessCheck build`, REST 계약 생성은 `./gradlew clean openapi3`

## spec 검토 결과

| 관점 | 확인 근거 |
|---|---|
| 계약 | DesktopAuthController의 공개 start에 429·Retry-After 및 503을 추가합니다. 기존 PKCE 요청·교환 응답은 유지합니다. |
| 실측 | 기존 삭제 쿼리와 스케줄러에서 한 배치 정리를 확인했습니다. 운영 요청량·DB 증가량은 측정하지 않았습니다. |
| 경계 | clientIpOf는 기존 신뢰 프록시 처리를 사용합니다. 기존 StringRedisTemplate과 Valkey 통합 테스트 기반을 재사용합니다. 웹·MCP는 admission을 호출하지 않습니다. |
| 되돌리기 | 스키마 변경은 없습니다. revert하면 제한이 사라져 누적 위험이 돌아오므로 저장소 복구·설정 조정을 우선합니다. |
| 열린 질문 | 실제 운영 유입과 backlog는 배포 뒤 관측합니다. 실측하지 않은 사고를 단정하지 않습니다. |

## 건드리는 것

| 파일·영역 | 변경 |
|---|---|
| DesktopAuthController·DesktopLoginAdmission | DB 저장 전 공유 IP·전역 유입 제한 |
| 예외·GlobalExceptionHandler·REST Docs | 429/Retry-After 및 503 계약 |
| DesktopAuthFlowJpaRepository·DesktopAuthHandler·CleanupDesktopAuthService·Scheduler | SKIP LOCKED, 배치별 커밋, 반복 상한과 지표 |
| DesktopAuthProperties | 유입 창·한도 및 정리 배치·시간 예산 설정 |
| DesktopLoginAdmissionIT·DesktopAuthHandlerIT·DesktopLoginAdmissionTest | 실제 저장소 동시성·저장 전 거부·장애 검증 |

## 순서

### 1. 저장 전 유입 제한과 오류 계약

- 공개 start에서 clientIpOf의 IP와 전역 한도를 하나의 Valkey Lua 실행으로 확인합니다. 초과와 장애에서는 handler.start를 호출하지 않습니다.
- 검증: `./gradlew test --tests '*Desktop*'`로 공유 한도·실제 DB 행 수 불변·장애 시 저장 호출 차단을 확인합니다.
- 되돌리기: 스키마 변경 없이 revert할 수 있지만 무제한 유입 위험을 다시 엽니다.

### 2. 만료 작업 분담과 제한된 반복

- 만료 삭제에 SKIP LOCKED를 적용하고 매 배치 트랜잭션을 종료합니다. 시간 예산은 다음 배치 시작을 멈추며 진행 중인 SQL을 강제로 취소하지 않습니다.
- 검증: 같은 집중 검사에서 다른 트랜잭션이 잠근 행을 기다리지 않는지, 활성 행 보존과 배치 상한·backlog 지표를 확인합니다.
- 되돌리기: 이전 정리로 돌아갈 수 있으나 처리량과 중복 선택 위험이 돌아옵니다.

### 3. 계약 미러 동기화

- 생성된 REST의 desktop/start 오류 응답만 docs 전용 계약 WT에 반영합니다. 다른 경로·components가 바뀌지 않았는지 의미 단위로 대조합니다.
- web 사본과 Orval 생성물은 부모의 web 통합 단계에서 같은 계약 변경을 반영합니다.
- 되돌리기: 서버 배포 전에는 변경 operation만 되돌립니다. 배포 후에는 실제 응답과 미러를 함께 맞춥니다.

## 마지막 관문

전체 `./gradlew clean openapi3`와 `./gradlew spotlessCheck build`, `codex exec review --base dev`를 통과한 뒤 통합합니다. 운영 반영 후 유입 허용·거부·장애와 정리 삭제량·시간·실패, 만료 backlog·최장 지연으로 수렴 여부를 확인합니다.

## 안 하는 것

운영 DB 직접 삭제·공격 부하 테스트·OAuth/PKCE 프로토콜 변경·웹/MCP 인증 변경은 하지 않습니다. 운영 악용이나 DB 증가를 확인한 것으로 기록하지 않습니다.
