# 빌드와 배포

마지막 갱신: 2026-12-24 (KST)

## 필요한 것

- Windows 10 또는 11 (개발 PC는 Windows 11)
- Python 3.11 (CI와 같은 버전). tkinter 포함 설치
- Git

개발 PC에는 Python 3.12만 있다. 12/24에 3.12로 구문 검사만 통과했고 프로그램 실행은 해 보지 않았다.

## 설치와 실행

작업 폴더에서 PowerShell로 실행한다.

```powershell
py -3.11 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe dudu_pc.py
```

- 게임이 관리자 권한이면 PowerShell도 관리자 권한으로 열어야 입력이 전달된다.
- 실행하면 `%APPDATA%\DuduPC\config.json`이 생긴다.
- `.venv`는 `.gitignore`에 없다. 커밋에 넣지 않게 조심한다.

## 실행 파일 만들기

```powershell
.\.venv\Scripts\python.exe -m pip install pyinstaller==6.11.1
.\.venv\Scripts\pyinstaller.exe --noconfirm --onefile --windowed --uac-admin --name DuduPC --add-data "assets;assets" dudu_pc.py
```

결과: `dist\DuduPC.exe`. 로컬 빌드는 아직 해 보지 않았다 (미검증).

## GitHub Actions

파일: `.github/workflows/build-pc.yml`

| 언제 | 결과 |
|---|---|
| `dudu-pc`에 푸시 | 설치 → 버전 만들기 → 창 띄우기 점검 → 아이콘 점검 → EXE → 빌드 결과 보관 |
| 직접 실행 (workflow_dispatch) | 같은 빌드. 배포 단계는 돌지 않음 |
| 그 밖의 브랜치에 푸시 (`collab/dudu-pc`, `claude/*`, `codex/*`) | 실행 안 됨 |

- 빌드 #1 (2026-12-19, `5b4ab64`) 성공. 지금까지 유일한 빌드다.
- `collab/dudu-pc`를 `dudu-pc`에 합쳐 푸시하면 문서만 바뀌어도 빌드가 돈다.
- 비밀 값은 쓰지 않는다. 배포에는 GitHub이 자동으로 주는 권한을 쓴다.

## 배포

**사용자가 지시할 때만 한다.** 지금까지 배포한 적이 없고 `dudu-pc-latest` 릴리즈도 없다.

`dudu-pc`에 푸시한 마지막 커밋 메시지에 대괄호로 감싼 `release`가 있으면 `dudu-pc-latest`에 EXE가 올라간다. 설명하려고 쓴 글자도 인식하므로 커밋 메시지에 그 표시를 적지 않는다.

서명하지 않은 프로그램이라 처음 실행할 때 "Windows의 PC 보호" 경고가 뜰 수 있다.

## 버전

`version.py`는 저장소에서 항상 `dev`다. CI가 `1.<빌드 번호>`로 다시 만든다. 직접 고치지 않는다.

## 빌드가 실패하면

| 단계 | 먼저 볼 것 |
|---|---|
| Install | `requirements.txt`의 버전이 Python 3.11용으로 있는지 |
| Smoke test (window) | `dudu_pc.py`의 화면 코드 오류. 로컬에서 `$env:DUDU_SMOKE = "1"`로 재현 |
| Smoke test (matcher) | `assets/debuff/`의 PNG 이름과 `engine.DEBUFFS` |
| Build exe | PyInstaller 버전, `--add-data` 경로 |
| Publish release | 저장소의 Actions 쓰기 권한 |

실패 사례는 아직 없다. 생기면 BUGS.md에 적는다.
