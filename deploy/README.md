# dotodo 배포

계정 전환 순서와 되돌리기 조건은 [account-cutover.md](../docs/account-cutover.md)를 먼저 확인합니다.

Jenkins의 **Pipeline script from SCM**으로 공개 저장소의 신뢰할 수 있는 배포 브랜치만 체크아웃하고, 두 작업을 등록합니다.

| Jenkins 작업 | Script Path |
| --- | --- |
| `dotodo-frontend` | `deploy/Jenkinsfile.frontend` |
| `dotodo-backend` | `deploy/Jenkinsfile.backend` |

 Ubuntu에서 실행되는 에이전트에는 `dotodo-docker` 라벨과 Git, Docker, Docker Compose, curl이 필요합니다. 이 에이전트는 Docker 권한을 사용하므로 배포 작업에 전용으로 할당합니다. 공개 PR 빌드에는 이 에이전트나 배포 설정을 연결하지 마세요.

두 작업이 각각 저장소를 폴링하고, 해당 서비스를 테스트·빌드한 뒤 Compose로 해당 컨테이너만 교체합니다. 배포 후 프런트와 API 응답을 확인하고, 실패하면 해당 서비스의 직전 이미지로 복구합니다.

서버의 `dockerhub-namespace` 파일에는 기존 이미지 이름의 접두어만 입력합니다. 설정 경로의 기본값은 `$HOME/.config/dotodo`입니다. 아래 DB 파일에는 줄바꿈 없이 값을 기록합니다.

| 파일 | 값 |
| --- | --- |
| `db/dotodo.db.url` | `jdbc:mysql://dotodo-mysql:3306/dotodo` |
| `db/dotodo.db.username` | dotodo 스키마 전용 MySQL 사용자 |
| `db/dotodo.db.password` | 사용자 비밀번호 |

설정 폴더와 `db` 폴더는 호스트에서 소유자만 접근할 수 있게 `0700`으로 둡니다. 컨테이너가 읽는 DB 파일 세 개는 `0444`로 두고 개별 읽기 전용 마운트를 사용합니다. MySQL은 기존 컨테이너를 `dotodo-database` 내부 Docker 네트워크에 연결하고 `dotodo-mysql` 별칭을 부여합니다. 전용 사용자의 권한을 이 네트워크의 서브넷과 dotodo 스키마로 제한합니다.

기존 HTTPS 가상 호스트 안에 `nginx-site.conf.example`의 location 설정을 넣습니다. 이 설정은 `/dotodo/`를 루프백의 프런트 컨테이너로, 컨테이너 Nginx는 `/api/`를 백엔드로 연결합니다. 새 API는 계정 세션을 검사합니다. 이전 Basic 인증 설정은 새 앱과 서버를 함께 배포할 때 제거하고, `Authorization` 헤더는 데스크톱 앱과 위젯의 Bearer 토큰을 위해 백엔드까지 전달합니다. `sudo nginx -t`로 검증한 뒤 `sudo systemctl reload nginx`를 실행합니다. 호스트 포트 기본값은 8088이며 변경 시 호스트 Nginx와 Jenkins 설정도 맞춥니다.

운영 DB 연결은 서버의 설정 파일로만 주입합니다. 외부 IP나 비밀번호를 이미지·Git에 넣지 않습니다. 서버와 MySQL이 같은 내부 Docker 네트워크에 있다면 내부 주소를 사용하고, 외부 DB가 꼭 필요한 경우 TLS를 강제하도록 JDBC URL을 설정합니다.

카카오 로그인을 활성화하려면 Kakao Developers에서 앱을 만든 뒤 서버 환경 변수 `DOTODO_KAKAO_CLIENT_ID`, `DOTODO_KAKAO_CLIENT_SECRET`, `DOTODO_KAKAO_REDIRECT_URI`, `DOTODO_KAKAO_ADMIN_KEY`를 설정합니다. Redirect URI는 공개 HTTPS 주소의 `/dotodo/api/auth/kakao/callback`입니다. 설정 전에는 카카오 버튼이 비활성화됩니다.

기존 공용 작업공간은 새 앱 배포 후 `dotodo` 계정을 만든 다음, `dotodo-backend` Jenkins 작업을 `LEGACY_OWNER=dotodo`로 한 번 실행해 이관합니다. 이관기는 `personal` 문서를 계정으로 복사하고 원본은 보존합니다. 대상 계정에 이미 할 일이 있으면 이관을 중단합니다. 이관 전에 DB 백업을 만들고 계정 소유를 확인하세요. 기본 빌드에서는 `LEGACY_OWNER`를 비워 둡니다.
