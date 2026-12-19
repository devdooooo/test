# 두두 오토클릭커 PC

PC 퍼플로 실행한 리니지 클래식 창을 보고 마우스 클릭·키 입력을 보내는 윈도우 프로그램.

- 1. 오토클릭: 정한 간격마다 클릭 또는 키
- 2. HP 색감지: 감시 지점이 빨강 → 빨강 아님이면 동작
- 3. 디버프 감지: 사일런스·커스 패럴라이즈·디케이 포션 아이콘 (기준 70/82/70%)
- 단축키: Ctrl+Alt+S 시작/정지, Ctrl+Alt+P 마우스 위치 잡기
- 게임 창이 맨 앞일 때만 입력을 보냄

빌드: dudu-pc 브랜치에 push → GitHub Actions(windows)가 PyInstaller로 DuduPC.exe 생성.
커밋 메시지에 [release] 가 있으면 릴리즈 dudu-pc-latest 에 올림.
