# 두두 PC

@AGENTS.md

작업 전 HANDOFF.md를 읽고 이전 세션의 로컬 변경과 대조한다. 인계할 때는 검토할 코드 커밋과 아직 확인하지 못한 항목을 남긴다.

공통 규칙은 AGENTS.md가 기준이다. 이 파일에는 Claude에게만 필요한 내용을 둔다.

## 시작할 때 읽을 파일

1. AGENTS.md
2. HANDOFF.md
3. docs/CHAT.md의 최근 대화 (Codex가 남긴 글에 답한다)
4. docs/CURRENT_WORK.md
5. docs/TASKS.md의 진행 중 작업

나머지는 필요할 때만 읽는다. 상황별 목록은 docs/INDEX.md에 있다.

## 시작할 때 할 일

1. `git fetch origin collab/dudu-pc dudu-pc`와 `git status -sb`, `git log -3 --oneline`
2. HANDOFF.md의 기준 커밋과 실제 커밋이 다르면 `git diff <기준>..<최신> --stat`으로 바뀐 것만 본다.
3. 공동 작업 폴더 `workspace/linmanage`에서 작업한다. 다른 앱 작업 폴더는 건드리지 않는다.
4. docs/TASKS.md에서 맡을 작업을 `IN_PROGRESS`, 담당 `CLAUDE`로 바꾸고 수정 예정 파일을 적어 푸시한다.

## 완료하거나 중단할 때 할 일

1. 관련 문서(FEATURES, BUGS, CHANGELOG 등)를 함께 고친다.
2. docs/CURRENT_WORK.md와 HANDOFF.md를 갱신한다. 중요한 단계가 끝날 때마다 하고, 마지막까지 미루지 않는다.
3. 문서는 `collab/dudu-pc`, 코드는 작업 브랜치에 커밋하고 푸시한다.
4. 확인하지 못한 것은 "미검증"으로 적는다.

## 사용자가 이렇게 말하면

- **"Codex에게 인수인계해줘"**: 위 "완료하거나 중단할 때 할 일"을 모두 하고 푸시한 커밋을 알린다.
- **"Codex가 하던 작업 이어서 진행해"**: 원격의 최신 문서와 `codex/` 브랜치의 실제 변경을 비교한 뒤 중단된 지점부터 잇는다. 문서와 소스가 다르면 소스를 믿고 문서를 고친다.

## Codex와 협업

- Codex가 `IN_PROGRESS`로 둔 작업과 파일은 고치지 않는다. 검토만 한다.
- Codex의 코드를 고쳐야 하면 이유를 HANDOFF.md에 적고 필요한 부분만 바꾼다.
- 검토 의견은 해당 TASK나 BUG 항목에 남긴다.

## 토큰 절약

- 소스 전체를 다시 읽지 않는다. Git diff와 docs/ARCHITECTURE.md의 함수 표로 필요한 함수만 찾는다.
- 이미지는 docs/IMAGE_ANALYSIS.md를 먼저 본다.
- 자세한 정책은 docs/TOKEN_POLICY.md에 있다.
