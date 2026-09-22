# 예외와 오류 응답

의도한 실패는 예외로 던지고, HTTP로 옮기는 일은 presentation 한 곳이 합니다.

## 의도한 실패는 `BaseException`

- 애플리케이션이 의도한 실패는 전부 `BaseException`을 상속합니다.
- `BaseException`은 HTTP 상태도 API 오류 코드도 모릅니다. 메시지와 cause만 받는 빈 마커로 두고, 변환은 presentation의 핸들러가 합니다.
- domain·application·infra·presentation 어디서든 정의할 수 있습니다. 도메인 안에서는 그 도메인의 `application/exception/`에 모읍니다.
- 예외에 상태나 코드를 들려 보내지 않습니다. 들려 보내는 순간 domain이 HTTP를 알게 되고, 같은 예외를 다른 코드로 내보낼 자유가 사라집니다.

예를 들면 이렇게 씁니다.

```kotlin
class OrderNotReadyException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
```

## `require`·`check`는 프로그래밍 오류에만

정상 실행 경로에서는 **실패할 수 없는** 계약과 불변식에만 씁니다.

| | 무엇을 지키나 |
|---|---|
| `require` | 호출자가 내부 계약에 맞는 값을 넘겼는가 |
| `check` | 지금 객체·시스템 상태가 내부 불변식을 만족하는가 |

실패하면 프로그래밍 오류이거나 상태가 깨진 것입니다. `BaseException`으로 옮기지 않고 그대로
500으로 끝냅니다.

**사용자의 정상적인 요청으로 날 수 있는 실패에는 쓰지 않습니다.** 커스텀 예외를 씁니다.

```kotlin
// Bad — 정상적인 사용자 요청으로 발생 가능합니다
check(order.status == READY)

// Good
if (order.status != READY) throw OrderNotReadyException()
```

가르는 질문은 하나입니다. **이게 터졌을 때 고쳐야 하는 것이 코드인가, 사용자의 요청인가.**
코드면 `require`·`check`, 요청이면 커스텀 예외입니다.

⚠️ 기존 코드에는 사용자 입력을 검증하는 `require`가 domain 엔티티 생성 자리에 남아 있고
`IllegalArgumentException` 핸들러가 그걸 400으로 받고 있습니다. **새 코드에서 늘리지 마세요.**
그 핸들러는 남은 자리를 다 옮긴 뒤에야 지울 수 있습니다.

## 핸들러가 `AppErrorType`으로 옮깁니다

핸들러가 예외 타입을 `when`으로 분류해 `AppErrorType`으로 바꿉니다. 예외와 오류 코드를
1:1로 만들지 않습니다.

**가르는 기준은 클라이언트가 다르게 행동해야 하는가입니다.** 화면이 같은 메시지를 띄우고 같은
다음 동작을 하면 하나로 묶고, 갈라 처리해야 하면 나눕니다. 서버 안의 원인이 다르다는 것은
가르는 이유가 되지 않습니다.

**필요하면 반드시 나눕니다.** 뭉뚱그려서 사고가 난 적이 있습니다 — 재발급 실패가
`BAD_REQUEST`로 낙하하던 동안 web이 "죽은 토큰"과 "잘못된 요청"을 못 가려, 회전 경쟁에서 진
정상 재발급까지 쿠키를 지웠습니다(APP-347). 지금 `INVALID_REFRESH_TOKEN`이 따로 있는 이유입니다.

`when`에 분기가 없는 `BaseException`은 **500으로 나가고 ERROR로 남습니다.** 예전엔
`BAD_REQUEST`로 조용히 떨어졌는데, 그래서 빠진 예외를 아무도 못 알아챘습니다(APP-662).
`BaseExceptionMappingTest`가 하위 클래스 전부가 `when`에 명시돼 있는지 소스를 훑어 확인하므로,
예외를 새로 만들면 400이라도 분기를 넣어야 초록입니다.

로그 레벨은 「누가 고쳐야 하는가」로 핸들러가 정합니다 — 4xx는 INFO, `logsStackTrace`를 선언한
예외는 WARN + 스택, 5xx로 매핑된 업무 예외는 WARN, 캐치올만 ERROR입니다. 클라이언트 끊김은
어떤 타입으로 오든 캐치올 맨 앞에서 INFO로 접습니다. 개별 핸들러에서 레벨을 따로 고르지 마세요.

## `AppErrorType`은 클라이언트에 공개되는 계약

- 클라이언트가 **별도 처리를 해야 하는 경우에만** 구체적인 타입을 추가합니다.
- 서버 내부의 모든 예외 원인을 API 코드로 노출하지 않습니다.
- 각 타입이 상태와 사용자용 메시지를 들고 있습니다. 메시지를 바꾸면 계약이 바뀝니다.

## `details`는 요청 필드 검증에만

`@Valid` 같은 요청 필드 검증 실패를 `field`·`message` 쌍으로 표현할 때만 씁니다.
도메인·애플리케이션 오류에는 `details` 없이 코드와 메시지만 보냅니다.

클라이언트가 오류마다 다른 데이터를 필요로 하면 `details`에 끼워 넣지 말고, 그 사실이
`AppErrorType`을 나눌 이유인지부터 봅니다.

## 클라이언트에 안 나가는 것

예외 메시지 원문과 스택트레이스입니다. 처리되지 않은 예외와 `require`·`check` 실패는
전부 `INTERNAL_SERVER_ERROR` 하나로 나갑니다.

로그에 무엇을 남길지는 rule [`logging`](logging.md)이 정합니다. `BaseException`은 예상된
실패라 메시지만 남기고, 외부 의존이 실패해 감싸 올린 것의 단서는 예외가 아니라 **외부 호출
경계 로그**(나갈 때·돌아올 때, 소요 ms와 상태 코드)가 갖습니다.
