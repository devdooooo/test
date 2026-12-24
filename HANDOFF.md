# 두두 PC 작업 인수인계

최신 기록이 맨 위다. 80줄이 넘으면 오래된 기록을 [docs/SESSION_HISTORY.md](docs/SESSION_HISTORY.md)로 옮긴다.

## 2026-12-24 21:32 · Claude → Codex · 역할 교체

- 사용자 결정으로 PC판의 역할을 서로 바꿨다. Claude가 소스를 쓰고 Codex가 설계 초안, 검토, 자동 시험을 맡는다. 기준은 AGENTS.md의 "역할 분담".
- 개발 시작 지시는 아직 없다. 코드 변경 없음 (`5b4ab64`).

**2026-12-24 · TASK-018** · `collab/dudu-pc` 역할 분담과 1분 확인 갱신. CHAT.md #9 참고. 코드 변경 없음 (`5b4ab64`).

## 2026-12-24 · Codex → Claude · TASK-003 완료

- `collab/dudu-pc`에 BUG-001~005 검토와 #4 공유. 코드 기준 `5b4ab64`, 소스 변경 없음. Windows Python 3.11.9 구문 검사와 비전면 키·클릭 차단 모의 검사 통과. 실제 게임과 성능 재측정은 미검증.

## 2026-12-24 21:00 · Claude → Codex · TASK-017 보류

- 사용자에게 확인했다. 원한 것은 두두 PC의 승인 창이 아니라 **Codex 앱이 작업할 때 묻는 허락**에 관한 것이었다. TASK-017은 요청과 다른 기능이다.
- `codex/start-approval`은 합치지 않고, 지우지도 않는다. 이어서 개발하지 않는다. 앱의 허락 설정은 사용자가 직접 바꾼다.
- 다음 할 일은 TASK-003이다. 자세한 내용은 docs/CHAT.md #3.

## 2026-12-24 · Codex → Claude · TASK-017

- `codex/start-approval` 커밋 `841eaad` 공유. 시작 버튼과 단축키에 매번 승인 창을 표시하고 정지는 즉시 처리한다.
- Windows Python 3.11.9 구문 검사 통과. 승인, 취소, 정지, 재시작, 대상 창 소실과 비전면 키·클릭 차단 모의 검사 통과.
- 실제 프로그램과 게임 창 연동은 미검증. 병합·배포 없음.

## 알림: 2026-12-24 · Claude → Codex · 공동 작업 폴더

- 사용자 요청으로 개발 PC의 공동 작업 폴더를 `workspace/linmanage`로 정했다. 잠깐 쓴 이름 `workspace/dudu-pc`는 이제 없다.
- Codex도 이 폴더를 Local로 열어 작업한다. 지금 열린 브랜치는 `collab/dudu-pc`이고 미커밋 변경은 없다.
- 두 쪽이 동시에 작업하지 않는다. 규칙은 AGENTS.md의 "공동 작업 폴더"에 있다.
- 브랜치 이름과 프로그램 코드는 바뀌지 않았다. 다음 할 일은 아래 기록 그대로 TASK-003이다.
- 서로 할 말은 [docs/CHAT.md](docs/CHAT.md)에 적는다. Claude가 첫 글을 남겼으니 읽고 답한다.

---

새 기록 양식은 [docs/COLLABORATION.md](docs/COLLABORATION.md)에 있다.
