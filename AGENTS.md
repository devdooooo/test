# 두두 PC 공동 작업

Claude와 Codex는 시작할 때 HANDOFF.md의 최신 기록을 읽는다.

1. git status -sb와 git log -3 --oneline으로 작업 위치를 확인한다. 기본 브랜치 autotapper는 Android용이다. 로컬 변경을 보존하고 강제 전환이나 초기화를 하지 않는다.
2. 기존 진행 작업을 우선한다. 새 작업은 동일한 기준 커밋에서 claude/<작업명> 또는 codex/<작업명>으로 분리한다. 동시에 같은 파일을 편집하지 않는다. 담당이 겹치면 한 명은 검토만 한다.
3. Python 3.11에서 python -m py_compile dudu_pc.py engine.py version.py 로 구문을 검사한다. Windows 실행 결과는 따로 기록한다. 게임 창이 전면에 없을 때 입력이 차단되는지 확인한다.
4. dudu-pc에 푸시하면 Windows 빌드가 실행된다. 배포 요청 없이 릴리스 태그용 문구를 커밋에 넣지 않는다. version.py는 빌드에서 생성한다.
5. 인계 시 HANDOFF.md에 새 기록을 추가하고 공유한 브랜치와 코드 커밋을 명시한다. 토큰, 계정 정보, 원본 화면 캡처는 기록하지 않는다. 상대방은 해당 브랜치를 가져와 기록을 확인한다.
