-- 외부 프로필·브라우저 정보를 자르지 않고 저장합니다. ID·토큰과 제품 입력 제한은 유지합니다.
ALTER TABLE sessions
    ALTER COLUMN user_agent TYPE TEXT,
    ALTER COLUMN ip_address TYPE TEXT;

ALTER TABLE users
    ALTER COLUMN name TYPE TEXT,
    ALTER COLUMN email TYPE VARCHAR(320);
