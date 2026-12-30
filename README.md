# admin-service

**인수인계 기준 · 2026-12-09 · 기능 명세서·API 명세서 작성 전**

서비스별 Git 저장소의 초기 문서와 작업 기준을 기능 명세서·API 명세서 작성 전 단계까지 정리했습니다. 팀 WBS는 아직 확정 전입니다. 이후 개발은 팀이 확정한 해당 서비스의 명세와 이슈를 기준으로 시작합니다.

## 서비스 역할 초안

권한이 있는 운영자의 회원·계약·거래 조회와 서비스 상태 확인, 관리자 감사 기록을 맡는다.

세부 API와 예외 처리는 기능 명세에서 정한다.

## 레포 문서

- [서비스 설계](docs/architecture/overview.md) · 담당 범위, 연동 관계, 미정 사항과 명세 작성 기준
- [개발 및 팀 협업 규칙](AGENTS.md) · 코딩, WBS, 커밋, PR, 리뷰 기준
- [팀 협업규칙](docs/협업규칙.md) · 브랜치·커밋·PR·리뷰 규칙 상세
- [API 명세 준비](docs/api/README.md) · 기능 명세 단계에서 확정할 API 범위
- [의사결정 기록](docs/decisions/README.md) · 설계 결정을 남기는 형식
- [데이터 명세 준비](docs/data/README.md) · 소유 데이터와 개인정보 보호 기준
- [프로젝트 기준](docs/project-context.md) · 서비스 범위와 결정 사항
- [개발 기여 안내](CONTRIBUTING.md) · 이슈, 브랜치, 커밋과 PR
- [로컬 실행 및 설정](docs/local-development.md) · 서비스 기동과 실행 설정
- [요구사항 정의 양식](docs/requirements/요구사항정의서.md) · 확정 후 해당 서비스 항목 반영
- [수행 계획서](docs/planning/수행계획서.md) · 팀 공통 계획을 기준으로 한 서비스별 범위, WBS와 검증
- [회의록](docs/meetings/README.md) · 이 서비스에 영향을 주는 결정과 후속 작업
- [회고](docs/retro/README.md) · 이 서비스의 구현·연동·검증 회고

## 로컬에서 관리자 로그인

1. infrastructure 저장소의 `local/.env`에 `SEED_OPERATOR_PASSWORD=<로컬에서만 쓸 비밀번호>` 한 줄을 더한다. 저장소를 나란히 두지 않았으면 실행 설정의 환경 변수로 준다.
   - 영문과 숫자만 72자까지 따옴표 없이 적고, 다른 곳에서 쓰는 비밀번호는 쓰지 않는다. `\`가 들어가거나 `${이름}`이 다른 설정값으로 바뀌면 적은 그대로 로그인되지 않는다.
   - 비어 있거나 72바이트를 넘거나 풀 수 없는 `${이름}`이 들어 있으면 서버는 켜지지만 계정은 들어가지 않고 경고 로그만 남는다.
   - `local/.env`가 없으면 infrastructure의 `local` 폴더에서 `./init-local-keys.sh`를 먼저 돌린다(Windows는 Git Bash). `.env.example`을 복사해 `.env`를 만들고 JWT 키와 경로를 채운다.
2. `local` 프로필로 켠다([로컬 실행 및 설정](docs/local-development.md)). 아래 계정 가운데 없는 것만 들어간다. 비밀번호는 모두 1의 값이다.

| 아이디 | 역할 | 상태 | 로그인 |
| --- | --- | --- | --- |
| `seed-admin` | `ADMIN` | `ACTIVE` | 됨 |
| `seed-risk` | `RISK_MANAGER` | `ACTIVE` | 됨 |
| `seed-viewer` | `VIEWER` | `ACTIVE` | 됨 |
| `seed-pending` | `VIEWER` | `PENDING` | 안 됨 |
| `seed-disabled` | `ADMIN` | `DISABLED` | 안 됨 |

이미 있는 계정은 고치지 않으므로, 나중에 `.env`의 값을 바꿔도 비밀번호는 처음 값 그대로다. 이 계정은 켜진 프로필에 `local`이 있을 때만 들어간다. `dev,local`처럼 다른 프로필과 함께 켜도 들어가므로 배포 환경에서는 `local`을 켜지 않는다.

## AI에 붙여넣을 작업 시작 문구

```text
바로바로 프로젝트의 admin-service 저장소에서 작업해줘.
먼저 AGENTS.md, docs/project-context.md, docs/architecture/overview.md, docs/협업규칙.md를 읽고, 현재 브랜치와 작업 상태를 확인해줘.
이 저장소의 초기 문서는 2026-12-09 기준으로 기능 명세서와 API 명세서 작성 전 단계까지 정리했어.
내가 제공하는 최신 팀 확정 명세와 이슈가 있으면 해당 서비스 범위에 적용해줘. 기존 초안과 차이가 있으면 알려줘.
명세가 아직 없다면 기능, API 경로, 요청·응답 형식, 이벤트 계약의 미정 사항을 정리하고 합의된 범위에서만 작업해줘.
팀 내부 문서가 제공되면 참고하되, 공개가 합의된 내용만 코드·문서·PR에 넣어줘.

작업할 이슈 / WBS 번호: [팀에서 발급한 경우 입력, 미확정이면 생략]
최신 기능 명세 / API 명세 경로: [있으면 입력]
이번에 진행할 작업: [입력]
```
