# HeyMoa API 배포

EC2에서는 Docker가 애플리케이션을 빌드하고 실행한다. EC2 호스트에 JDK나 Gradle을
설치하지 않는다. `deploy.sh`가 RDS 관리형 Secret을 읽어 환경변수로 주입하고,
Docker의 builder 단계가 `bootJar`를 만든 뒤 JRE 실행 이미지를 생성한다.

## 사전 조건

EC2에 다음 명령이 설치되어 있어야 한다.

```bash
docker --version
docker compose version
aws --version
jq --version
```

EC2에 연결된 IAM Role에는 대상 RDS Secret의
`secretsmanager:GetSecretValue` 권한이 있어야 한다. EC2에 AWS Access Key를 저장하거나
`aws configure`를 실행하지 않는다.

IAM Role 적용 여부는 다음 명령으로 확인한다.

```bash
aws sts get-caller-identity
```

## `.env.prod`

`.env.prod`는 저장소 루트에 둔다. 예를 들어 저장소가
`/home/ubuntu/heymoa-server`에 있다면 파일 경로는
`/home/ubuntu/heymoa-server/.env.prod`이다.

현재 필요한 값은 다음과 같다.

```dotenv
DB_HOST=heymoa-postgres.cb8mcs8m8yru.ap-northeast-2.rds.amazonaws.com
DB_PORT=5432
DB_NAME=postgres

OAUTH2_GOOGLE_CLIENT_ID=
OAUTH2_GOOGLE_CLIENT_SECRET=
ACCESS_TOKEN_SECRET=
REFRESH_TOKEN_HASH_SECRET=
ELEVENLABS_API_KEY=

# 도구 연동(APP-68) — 아래 8개는 필수. 없으면 컨테이너가 기동에 실패한다.
INTEGRATION_TOKEN_ENCRYPTION_KEY=
INTEGRATION_TOKEN_ENCRYPTION_SALT=
INTEGRATION_OAUTH_STATE_KEY=
INTERNAL_API_TOKEN=
OAUTH2_LINEAR_CLIENT_ID=
OAUTH2_LINEAR_CLIENT_SECRET=
OAUTH2_GITHUB_CLIENT_ID=
OAUTH2_GITHUB_CLIENT_SECRET=

# heymoa-ai 별도 EC2(APP-190) — 아래 2개도 필수. 없으면 컨테이너가 기동에 실패한다.
ANALYSIS_AI_BASE_URL=
ANALYSIS_AI_CALLBACK_BASE_URL=
```

`INTEGRATION_TOKEN_ENCRYPTION_KEY`는 임의의 비밀 문자열, `INTEGRATION_TOKEN_ENCRYPTION_SALT`는
**16진수(hex) 문자열**이어야 한다(예: `openssl rand -hex 8`). `INTEGRATION_OAUTH_STATE_KEY`는 HMAC 서명 키다.
`INTERNAL_API_TOKEN`은 heymoa-ai가 내부 조회 API 호출 시 보내는 공유 시크릿이다(`openssl rand -hex 32` 권장) — heymoa-ai 배포에도 같은 값을 설정한다.
`OAUTH2_LINEAR_*`/`OAUTH2_GITHUB_*`는 각 provider OAuth 앱의 client id/secret이며, provider 콘솔에
redirect URI `{api-base-url}/v1/integrations/{LINEAR|GITHUB}/callback`를 등록해야 한다.

`ANALYSIS_AI_BASE_URL`은 heymoa-ai가 떠 있는 EC2의 **사설(private) IP**에 `:8000`을 붙인 값이다
(예: `http://10.30.x.x:8000`). `ANALYSIS_AI_CALLBACK_BASE_URL`은 반대 방향으로, heymoa-ai가 분석
결과 콜백과 컨텍스트 조회 API를 호출할 때 쓰는 **이 서버 자신의 사설 IP**다(예: `http://10.30.12.229:8080`).
둘 다 퍼블릭 IP나 도메인이 아니라 VPC 내부 사설 IP를 쓴다 — 두 EC2 사이에는 인터넷 게이트웨이를
거치지 않는다. 이 값이 바뀌는 경우(heymoa-ai EC2 재생성 등)는 [문제 확인](#문제-확인)의
`analysis.ai` 관련 오류를 참고한다.

`ELEVENLABS_API_KEY`를 사용하지 않을 때는 빈 값으로 둘 수 있다. RDS 관리형 Secret에는
`username`과 `password`만 있으므로 이 두 값만 `deploy.sh`가 Secrets Manager에서 읽는다.
RDS endpoint인 `DB_HOST`, PostgreSQL 포트인 `DB_PORT`, 접속할 데이터베이스인 `DB_NAME`은
`.env.prod`에 둔다. `OPENAI_API_KEY`와 `TZ`는 현재 API 운영 설정에서 사용하지 않는다.

파일에는 Secret이 있으므로 권한을 제한한다.

```bash
chmod 600 .env.prod
chmod 700 deploy/app/deploy.sh
```

`.env.prod`는 Git에 커밋하지 않는다.

## 최초 배포

명령은 저장소 루트에서 실행한다.

```bash
cd /home/ubuntu/heymoa-server
git switch dev
git pull --ff-only origin dev
./deploy/app/deploy.sh
```

저장소 위치가 다르면 첫 번째 `cd`만 실제 경로에 맞춘다. `deploy.sh`는 자신의 위치를
기준으로 저장소 루트를 찾으므로 절대 경로로 실행해도 된다.

기본 AWS 리전과 DB Secret ID는 스크립트에 설정되어 있다. 다른 값을 사용할 때만 실행
환경변수로 덮어쓴다.

```bash
AWS_REGION=ap-northeast-2 \
DB_SECRET_ID='rds!db-다른-secret-id' \
./deploy/app/deploy.sh
```

## 새 버전 배포

반복 배포도 같은 순서로 진행한다.

```bash
cd /home/ubuntu/heymoa-server
git pull --ff-only origin dev
./deploy/app/deploy.sh
```

스크립트가 실행하는 핵심 명령은 다음과 같다.

```bash
docker compose \
  --env-file .env.prod \
  -f deploy/app/compose.yml \
  up -d --build api-server
```

이 명령만 직접 실행하면 RDS Secret에서 가져오는 `DB_USERNAME`, `DB_PASSWORD`가 없어서
실패한다. 실제 배포에는 항상 `deploy.sh`를 사용한다.

`--build`가 Docker 내부에서 최신 소스로 JAR와 이미지를 다시 만든다. 빌드가 성공하면
Compose가 기존 컨테이너를 새 이미지로 교체한다. 빌드가 실패하면 새 이미지로 교체하지
않으므로 기존 컨테이너는 계속 실행된다.

Secret이 회전된 경우에도 `deploy.sh`를 다시 실행해야 한다. `docker restart`만 하면 기존
컨테이너에 저장된 환경변수가 유지되어 새 Secret이 반영되지 않는다.

## 상태와 로그 확인

실행 상태:

```bash
docker ps --filter name=heymoa-app
```

최근 로그:

```bash
docker logs --tail 200 heymoa-app
```

실시간 로그:

```bash
docker logs --tail 200 --follow heymoa-app
```

`docker logs`는 **현재 컨테이너의 로그만** 보여준다. 배포는 컨테이너를 교체하므로 이전
배포의 로그는 여기서 사라진다. 배포 이전 기록은 호스트의 파일을 본다.

```bash
sudo tail -n 200 -f /var/log/heymoa/app.log
sudo zgrep 'ERROR' /var/log/heymoa/app.*.log.gz
```

`prod` 프로파일에서 logback이 `/var/log/heymoa`에 롤링 저장한다(파일 50MB, 보관 14일,
합계 1GB 중 먼저 걸리는 상한 적용, 지난 파일은 `.gz` 압축). 이 디렉터리는 컨테이너에
바인드 마운트되어 있어 컨테이너를 지워도 남는다. 저장 위치를 바꾸려면 `LOG_DIR`
환경변수와 `compose.yml`의 볼륨 경로를 같이 바꾼다.

애플리케이션과 DB 연결 상태:

```bash
curl --fail --silent --show-error \
  http://127.0.0.1:8081/actuator/health
```

정상이면 `status`가 `UP`인 JSON이 반환된다. actuator의 `8081`은 EC2의
`127.0.0.1`에만 바인딩되어 외부 인터넷에 공개되지 않는다.

애플리케이션 API의 `8080`은 heymoa-ai가 콜백·컨텍스트 조회로 호출해야 해서
**루프백에 묶지 않는다.** 인터넷에서 접근되지 않는 것은 EC2 보안 그룹이 담당한다 —
인바운드는 `heymoa-ai-sg`(heymoa-ai EC2)에서만 허용하고, 그 외 원본은 전부 막는다.
이 보안 그룹 규칙이 없는 상태로 배포하면 API가 서브넷 전체에 열린다.

컨테이너 내부 셸:

```bash
docker exec -it heymoa-app sh
```

컨테이너 환경변수에는 Secret이 포함되므로 전체 환경변수를 출력하거나
`docker inspect` 결과를 공유하지 않는다.

## 재시작과 중지

같은 이미지와 같은 Secret 값으로 단순 재시작:

```bash
docker restart heymoa-app
```

컨테이너 중지:

```bash
docker stop heymoa-app
```

중지된 컨테이너 시작:

```bash
docker start heymoa-app
```

코드나 `.env.prod`, DB Secret이 변경되었다면 `docker restart` 대신 반드시 새 배포를
실행한다.

```bash
git pull --ff-only origin dev
./deploy/app/deploy.sh
```

## 문제 확인

컨테이너가 반복 재시작하면 먼저 상태와 로그를 확인한다.

```bash
docker ps --all --filter name=heymoa-app
docker logs --tail 300 heymoa-app
```

Secret 조회만 확인할 때는 값을 화면에 출력하지 않고 ARN만 조회한다.

```bash
aws secretsmanager get-secret-value \
  --region ap-northeast-2 \
  --secret-id 'rds!db-6e699368-28b6-44df-a65c-203c66dc1d32' \
  --query ARN \
  --output text \
  --no-cli-pager
```

주요 실패 원인은 다음과 같다.

- `AccessDeniedException`: EC2 IAM Role의 Secret 읽기 권한 확인
- `Required command not found`: EC2에 표시된 명령 설치
- Compose의 `is required` 오류: `.env.prod`의 필수 앱 설정 확인
- DB 연결 실패: RDS Security Group, Secret 상태, `DB_NAME=postgres` 확인
- Docker 빌드 중 메모리 부족: 기존 불필요 컨테이너와 이미지 사용량 확인
- 분석 요청이 안 나가거나(`analysis.ai.base-url` 오류) 콜백이 안 옴: `.env.prod`의
  `ANALYSIS_AI_BASE_URL`·`ANALYSIS_AI_CALLBACK_BASE_URL`이 heymoa-ai EC2의 실제 사설
  IP로 설정됐는지 확인. heymoa-ai EC2를 재생성했다면 사설 IP가 바뀌었을 수 있다
- heymoa-ai 쪽에서 `/internal/**` 호출이 401: 이 서버의 `INTERNAL_API_TOKEN`과
  heymoa-ai `.env`의 `INTERNAL_TOKEN`이 같은 값인지 확인(변수명은 repo마다 다르다)
- heymoa-ai에서 이 서버로 연결 자체가 안 됨: `heymoa-app-sg` 인바운드에 8080이
  `heymoa-ai-sg` 원본으로 등록됐는지 확인
