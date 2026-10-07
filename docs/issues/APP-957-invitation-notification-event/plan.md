# 초대 알림 이벤트화 — 인증 · 연동 접점 정리 — 구현 기록

- 이슈: APP-957 (PRO-57-I15)

## 변경

1. **초대 알림 이벤트화.** `CreateWorkspaceInvitationService` 가 `AppendNotificationHandler` 를 직접 부르던 것을 `shared/application/event/WorkspaceInvitationCreatedEvent(inviteeUserId, invitationId)` 발행으로 바꿨다(가입자 수신자가 있을 때만). 알림 쪽 `AppendWorkspaceInvitationNotificationOnInvitationCreated` 가 `@EventListener`(동기)로 받는다. 같은 트랜잭션이라 리스너가 던지면 초대도 롤백된다(이전 직접 호출과 같다). `AppendNotificationHandler` 는 그대로 둔다.
2. **기준선.** `event-listener-timing.txt` 에 `listener ... SYNC` 한 줄과, 시험이 소스의 발행 지점과 줄 단위로 맞대므로 필요한 `publish ... tx=ANNOT` 한 줄을 더했다. 기존 줄은 그대로다. 리스너가 하나라 `order` 줄은 없다.
3. **데스크톱 연결 접점 뒤집기.** 연동이 `DesktopConnectionPort`(`start`·`claimProvider`)·`DesktopConnectionClaim`(+`callbackUri`)·`DesktopConnectionTicketRequest/Response` 와 nonce 쿠키 접두어 상수를 소유하고, 인증의 `DesktopConnectionAdapter`(auth/application)가 `DesktopAuthHandler` 로 구현한다. `IntegrationController` 의 `com.heymoa.auth` import 는 0건. `DesktopBrowserAuthHandler.callback` 의 provider 분기는 `DesktopConnectionClaim.callbackUri` 로 위임한다(URI 문자열 동일). 콜백 엔드포인트·응답 계약은 그대로 — 응답 클래스는 `DesktopConnectionTicketResponse` 로 갈렸지만 JSON 형태(`authorizeUrl`)와 문서 스키마 이름은 같다.
4. **허용 목록.** `backward-imports.txt` 에서 5줄 삭제(워크스페이스→알림 1, 연동→인증 4). 새 줄 없음.
5. **규칙 문서.** `harness/rules/architecture.md` 포트·이벤트 문단에 두 사례를 한 문장으로 더했다.

## 시험

- 새: `CreateWorkspaceInvitationServiceIT` 에 「알림 저장이 실패하면 초대도 남지 않는다」·「초대 저장이 실패하면 알림도 남지 않는다」. 대상 테이블에 INSERT 거부 트리거를 걸었다 거두는 방식이라 새 Spring 컨텍스트나 `@MockkBean` 이 없다.
- 컨트롤러를 만드는 기존 시험(`IntegrationControllerLogTest`·`DesktopIntegrationCallbackTest`·`ConcurrentIntegrationFlowTest`·`DesktopAuthHandlerIT`)과 `AbstractWebTest`·`IntegrationControllerDocsTest` 는 주입 타입만 포트로 바꿨고 단언은 그대로다.

## 증거

- `rg -l 'import com[.]heymoa[.]notification' src/main/kotlin/com/heymoa/workspace` · `rg -l 'import com[.]heymoa[.]auth' src/main/kotlin/com/heymoa/integration` 결과 없음.
- `./gradlew spotlessCheck build` 통과. 계약 해시(`contract.sh compare`) 차이 없음. 테스트 결과 대조: 빠진 줄 0, 늘어난 줄은 이 이슈 2건과 프로젝트 브랜치의 앞선 이슈들이 더한 시험.
- 리스너·인벤토리 대조: 이 이슈의 리스너·발행·빈(`desktopConnectionAdapter`, 리스너)만 새로 보이고 나머지 차이는 선행 이슈(APP-966 `@Order`, 설정 타입 이동 등) 몫이다.

## 남은 위험·충돌 가능 파일

- 형제 이슈와 `backward-imports.txt`·`event-listener-timing.txt`·`architecture.md`·`AbstractWebTest.kt` 가 겹칠 수 있다.
- 알림 → 워크스페이스는 읽기 조인이라 남는다(이슈 범위 밖).
