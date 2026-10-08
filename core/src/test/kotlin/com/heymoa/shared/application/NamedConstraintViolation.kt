package com.heymoa.shared.application

import java.sql.SQLException

/**
 * 공용 계층 시험이 쓰는 제약 위반 흉내. 공용 계층은 Hibernate 를 몰라서(I46) 진짜 `ConstraintViolationException` 을 못 만든다.
 * `DbConstraint.violates` 가 읽는 것은 `getConstraintName()` 하나라 같은 모양이면 충분하고, 진짜 예외로 닿는 경로는
 * 조립 모듈의 `*IT` 가 본다.
 */
class NamedConstraintViolation(message: String, val constraintName: String) : SQLException(message)
