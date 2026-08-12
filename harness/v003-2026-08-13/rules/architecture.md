# 레이어와 엔티티

## 서비스는 유스케이스 하나

- 서비스 클래스 하나가 유스케이스 하나를 맡습니다. `@Service`로 직접 선언하고, 동사형 접두어 + `Service` 접미어로 이름 짓습니다 (`CreateAnalysisReceiptService`).
- **진입 메서드는 `operator fun invoke`입니다.** 유스케이스가 하나뿐이라 이름을 또 지을 것이 없고, 호출부가 `createWorkspaceService(command)`로 읽힙니다. `execute`·`handle` 같은 이름을 새로 만들지 않습니다.
- **예외는 SSE 스트림을 여는 컨트롤러가 열기 전/후를 나눠 불러야 하는 자리뿐입니다.** 스트림 헤더를 쓴 뒤에는 4xx를 낼 수 없으므로 검증이 먼저 나와야 하고, 락은 스트림보다 오래 살아야 합니다 — 둘 다 진입점이 하나일 수 없습니다. 지금 해당하는 것은 `RelayAgentChatMessageService`(검증 후 중계)와 `RelayNoteSharedChatMessageService`(락 획득·해제와 중계) 둘입니다. 이때는 의미 있는 이름을 씁니다. **이 예외를 넓히지 마세요** — public 메서드가 둘 이상이면 먼저 "유스케이스 하나"를 어긴 것이 아닌지 의심합니다.
- `UseCase` 인터페이스를 따로 두지 않습니다. 구현이 하나뿐인 인터페이스는 보일러플레이트입니다 (YAGNI).

## 의존 방향은 한쪽입니다

**`Service → Service` 직접 호출을 금지합니다.** 순환 참조가 생기고 결합도가 올라갑니다.
여러 서비스가 공유하는 로직이나 컨트롤러에 직접 노출되지 않는 조율 로직은 `Handler`
(application 계층)로 내립니다.

```
Service → Handler → Repository/Infra
```

hook으로 막지 않습니다 — 경로가 아니라 코드 구조라 경로 판정이 안 됩니다. ArchUnit/Konsist
같은 강제 도구도 **도입하지 않기로 했습니다.** 리뷰가 유일한 감지기입니다.

## 조회는 DAO로 가릅니다

- 목록·상세 조합·통계 요약처럼 화면 조회에 최적화된 코드는 Repository가 아니라 `Dao`/`QueryDao`에 둡니다.
- 구현은 Querydsl `JPAQueryFactory`를 씁니다.
- **`Projections.constructor(...)`를 쓰지 않습니다.** 문자열·생성자 매칭 오류가 컴파일에 안 잡힙니다. `@QueryProjection` 기반 Q DTO를 씁니다.
- 조회 DAO는 side effect를 만들지 않습니다 — 상태 변경, aggregate row 생성, 외부 HTTP 호출 금지.

## 엔티티는 스스로를 지킵니다

- 생성 시 불변식 검증이나 정규화가 필요하면 주 생성자를 `private`으로 두고 의미 있는 정적 팩토리로 만듭니다. Hibernate용 기본 생성자를 애플리케이션 생성 API로 쓰지 않습니다.
- 검증·정규화는 private 생성자의 프로퍼티 초기화 시점에 둡니다. 그래야 모든 팩토리 경로가 같은 불변식을 지납니다.
- public setter를 노출하지 않습니다. 변경이 필요하면 Hibernate 프록시가 getter를 오버라이드할 수 있게 `protected set`으로 제한합니다.
- 영속 프로퍼티에 `final`을 붙이지 않습니다 — `allOpen`이 `@Entity` 프로퍼티를 open으로 바꿔야 합니다.
- 상태 변경은 검증·정규화를 수행하는 도메인 메서드로만 합니다.
