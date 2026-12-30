# admin-service 로컬 실행

**기능 명세서 작성 전 초안 · GitHub 저장소 초기 구성**

## 실행

실행 환경과 프로젝트 초기화가 끝나면 서비스 저장소 루트에서 실행합니다. 연동 서비스는 [서비스 경계](architecture/overview.md)에서 확인합니다.

Java 17과 Gradle Wrapper를 적용할 때의 명령입니다.

```powershell
.\gradlew.bat build
.\gradlew.bat bootRun
```

macOS·Linux에서는 `./gradlew build`, `./gradlew bootRun`을 사용합니다.

| 서비스 | 로컬 포트(`local` 프로필) | 상태 확인 |
| --- | --- | --- |
| `admin-service` | 8085 | Actuator 구성 후 `/actuator/health` |

`local` 프로필은 이 포트로 뜹니다. gateway의 local 설정이 이 포트로 요청을 보냅니다. 다른 포트가 필요하면 `SERVER_PORT`를 줍니다.

## DB (로컬)

표는 Flyway가 만든다. 서비스가 켜질 때 `src/main/resources/db/migration`의 파일을 차례로 올린다(공통 표가 없어 V1부터 이 서비스의 표).

1. infrastructure 저장소 `local` 폴더에서 `docker compose up -d mariadb valkey`로 앱 DB와 Valkey(관리자 로그인 상태)를 띄운다. 처음이거나 DB 계정이 바뀐 뒤라면 그 폴더 README의 "표가 바뀌었을 때" 절 순서로 볼륨을 다시 만든다.
2. `local` 프로필과 DB 비밀번호를 주고 실행한다. 비밀번호는 infrastructure `local/.env`의 `LOCAL_DB_PASSWORD` 값이다. DB 포트를 바꿨다면 `LOCAL_DB_PORT`도 준다.
   - IntelliJ: 실행 설정의 Active profiles에 `local`, Environment variables에 `LOCAL_DB_PASSWORD=<값>`
   - 명령줄: `$env:LOCAL_DB_PASSWORD='<값>'; .\gradlew.bat bootRun --args='--spring.profiles.active=local'`
3. 처음 켜면 로그에 `Successfully applied 1 migration`가 나온다. 표는 `admin_mig` 계정이 만들고, 서비스는 `admin_app` 계정으로 데이터만 읽고 쓴다.

- Compose 없이 띄우려면 테스트 쪽 `TestAdminServiceApplication`을 실행한다(명령줄 `.\gradlew.bat bootTestRun`). Docker로 임시 MariaDB를 띄워 같은 파일을 올린다.
- migration 파일은 DB 담당이 원본 스키마에서 만든다. develop에 들어간 파일은 고치지 않는다(이미 올린 DB가 체크섬이 달라 뜨지 않는다). 표를 바꿔야 하면 DB 담당에게 요청하고, 바뀐 부분은 `V2__설명.sql`처럼 새 번호 파일로 더한다.

## 관리자 로그인 (로컬)

- 로그인할 운영자 계정과 비밀번호를 정하는 곳은 [README](../README.md#로컬에서-관리자-로그인)에 있다.
- 관리자 토큰은 `JWT_ADMIN_PRIVATE_KEY_LOCATION`의 개인 키로 서명한다. `local` 프로필은 infrastructure `local/.env`에서 읽고, 없으면 임시 키를 만든다. 임시 키로 만든 토큰은 gateway에서 401이 된다.
- `local`, `test`가 아닌 프로필은 이 값이 없으면 뜨지 않는다.
- `.env.example`을 복사만 해서 키 경로가 예시 값(`<내계정>`)이면 `local`도 뜨지 않는다. infrastructure `local`에서 `./init-local-keys.sh`를 돌리면 키와 경로가 채워진다.
- Valkey는 비워 두면 `localhost:6379`에 TLS 없이 붙는다. Valkey에 연결하지 못하면 관리자 API와 `/actuator/health`는 모두 503이다.
- 관리자 API(`/api/v1/admin/**`)를 새로 만들면 로그인 확인은 저절로 걸린다. 역할을 제한하려면 메서드에 `@AllowedRoles`를 붙인다.

## 다른 서비스 호출 (로컬)

- 회원 조회는 user-service의 내부 API를 부른다. `local` 프로필은 `http://localhost:8089`로 부르고, 다르면 `USER_URL`을 준다.
- 이상 건 조회와 재반환은 trade-service의 내부 API를 부른다. `local` 프로필은 `http://localhost:8083`으로 부르고, 다르면 `TRADE_URL`을 준다.
- 부르는 서비스와 `SERVICE_TOKEN`이 같아야 한다. 회원 조회는 다르거나 user-service가 꺼져 있으면 503 `UPSTREAM_UNAVAILABLE`이다.

## 서비스 상태 확인 (로컬)

- 서비스가 켜지면 30초마다 gateway, user, contract, trade, document, notification, ai, admin의 상태 주소를 부른다. 로컬에서 켜지 않은 서비스는 「응답 없음」이 정상이다.
- 주소는 `application.yaml`의 `br.service-health.urls`에 있고 `USER_URL` 같은 환경 변수로 바꾼다. ai만 `/health`이고 나머지는 `/actuator/health`다.
- 결과는 메모리에만 둔다. 파드가 여러 개면 파드마다 따로 확인해서 잠깐 다르게 보일 수 있다.
- `GRAFANA_URL`을 주면 응답에 링크만 들어간다. 그래프를 끼워 넣는 주소와 토큰은 아직 없다.

## 환경 변수와 배포

로컬 연동은 서비스 설정 또는 팀 Compose 설정에서 주입합니다. 컨테이너와 배포 설정은 운영 문서에서 합의한 방식으로 관리합니다. 비밀값은 실행 환경에서 주입하고 저장소에는 필요한 이름만 기록합니다.
