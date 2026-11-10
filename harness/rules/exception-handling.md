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

**사용자 입력은 DTO가 막습니다.** `IllegalArgumentException` 핸들러는 없앴습니다(APP-665) —
`require` 실패는 500 + ERROR입니다. 그래서 공개 엔드포인트의 값은 도메인 가드에 닿기 전에
DTO에서 걸러야 하고, 안 그러면 사용자가 보낸 값이 우리 알람을 울립니다.

DTO 제약은 **도메인과 같은 기준으로** 써야 합니다. 표준 `@NotBlank`·`@Size`가 도메인과 갈리는
자리가 있어서 전용 제약 둘을 둡니다 — `common/presentation/api/validation/`의
`@NormalizedNotBlank`와 `@TrimmedSize`입니다. 왜 표준으로는 안 되는지는 그 KDoc이 정합니다.
상한 숫자는 도메인 상수를 가리켜 두 층이 갈리지 않게 합니다.

**컨테이너 요소 검증은 타입 인자에 답니다** — `List<@Valid X>`. 필드에 `@field:Valid val xs: List<X>` 로
달면 요청마다 `HV000271` WARN 이 납니다(APP-1391). `ContainerValidAnnotationTest` 가 막습니다.

내부 콜백(ai → server)은 다릅니다. 거기 값이 도메인 가드에 걸리면 **부르는 쪽 버그**라
500 + ERROR가 맞습니다.

## 핸들러가 `AppErrorType`으로 옮깁니다

핸들러가 예외 타입을 `when`으로 분류해 `AppErrorType`으로 바꿉니다. 그 `when`(매핑 표)은 핸들러와 같은 패키지의
`ErrorTypeMapping.kt`에 있는 최상위 함수 `errorTypeOf`이고, 핸들러 파일에는 로그 레벨과 응답 조립만 남습니다. 예외와 오류 코드를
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
