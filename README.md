# 두두 턴사냥 · 두두 ATS 매니저

리니지 클래식 + 폰 퍼플(가로)용 ATS 안드로이드 앱 두 개. 같은 코드는 `common` 한 곳에 있고, 고치면 두 앱에 같이 들어감.

| 폴더 | 내용 |
|---|---|
| `common/` | 플로팅 바, 키설정·위치 편집, 화면·글자 읽기, 상점 개수 입력, 인증·관리자, 업데이트, 녹화·기록·문제 신고, 위험할 때 텔레포트(HP·공격 알림·에틴), 설정 화면 틀 |
| `turnhunt/` | 두두 턴사냥: 사냥 순서와 설정 ([README](turnhunt/README.md)) |
| `elfats/` | 두두 ATS 매니저: 사냥 순서와 설정, 활동 기록, 몬스터 학습 ([README](elfats/README.md)) |

## 코드 나누는 법

- `common` 은 따로 빌드되는 모듈이 아니라 두 앱에 같이 들어가는 소스 폴더. 그래서 앱 코드(`App`, `Front`, `Hunter`, `Prefs`, `Vision`, `Spot`, `Key` …)를 이름 그대로 부를 수 있음. 두 앱에 같은 이름으로 있어야 함.
- 앱마다 다른 값은 `common/…/AppSpec.kt` 에 정의하고 `<앱>/…/App.kt` 에서 채움.
- `VisionBase`·`PrefsBase`·`HunterBase`·`SettingsActivity`·`TapService` 는 공통 부분, 앱 폴더의 하위 클래스가 앱 전용 부분.
- 그림(`assets/tpl`)도 두 앱이 같이 쓰면 `common`, 아니면 앱 폴더. 같은 이름이 양쪽에 있으면 빌드가 안 됨.

## 바꾸면 쓰던 사람에게 문제가 생기는 것

- `applicationId`, `App.id`, `App.folder`, 서명 키: 업데이트·기기코드(인증)가 끊김
- `com.devdooooo.<앱>.TapService` 이름: 켜 둔 접근성이 꺼짐
- `com.devdooooo.<앱>.MainActivity` 이름: 홈 화면 아이콘이 사라짐
- `Prefs` 저장 이름, `Spot`·`Key` 이름: 저장된 설정·위치가 처음 값으로 돌아감
- `.github/workflows/build-<앱>.yml` 파일 이름: 빌드 번호(versionCode)가 다시 시작해 업데이트가 안 보임
- **`turnhunt` 브랜치의 `license/` 폴더**: 두 앱이 인증·로그 서버 주소와 차단 명단을 여기서 받음. 브랜치를 지우거나 옮기지 말 것 (이 브랜치에는 일부러 두지 않음)

## 빌드와 릴리즈

- `hunt` 브랜치에 push → 바뀐 앱만 빌드 (`common` 이 바뀌면 둘 다). 빌드 때 시험(`src/test`)이 틀리면 APK가 안 나옴.
- 배포는 **배포용(release) APK** 만 올림 (`assembleRelease`, 고정 키로 서명). 개발용(debug) APK 는 릴리즈·Actions 결과물로 내보내지 않음. 난독화(minify)는 꺼 둠 — 켜면 OpenCV·접근성이 깨질 수 있어 따로 확인한 뒤에만.
- 릴리즈: `<앱>/version.txt` 를 올리고 커밋 메시지에 `[release turnhunt]`, `[release elfats]` 또는 `[release all]`. 그냥 `[release]` 는 아무것도 릴리즈하지 않음.
