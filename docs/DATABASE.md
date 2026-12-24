# 데이터 저장

마지막 갱신: 2026-12-24 (KST)

## 데이터베이스: 미사용

PC판은 데이터베이스를 쓰지 않는다. 테이블과 컬럼도 없다. 서버로 보내는 데이터도 없다.

## 저장하는 것

| 데이터 | 방식 | 위치 |
|---|---|---|
| 사용자 설정 | JSON 파일 1개 | `%APPDATA%\DuduPC\config.json` |
| 디버프 아이콘 | PNG 파일, 읽기 전용 | `assets/debuff/`, 실행 파일 안에 포함 |

로그, 화면 캡처, 감지 기록은 저장하지 않는다. 감지 상태는 메모리(`Engine.state`)에만 있고 끄면 사라진다.

## JSON 구조

```json
{
 "window": "", "tap_gap": 150, "restore_cursor": true, "sound": true,
 "auto":   {"enabled": false, "items": [{"action": {"type": "key", "key": "F7"}, "ms": 1000}]},
 "watch":  {"enabled": false, "interval": 200, "cooldown": 1000,
            "items": [{"x": 586, "y": 1092, "on": true,
                       "action": {"type": "key", "key": "F7"}, "times": 1, "delay": 300}]},
 "debuff": {"enabled": false, "interval": 300, "cooldown": 3000,
            "areas": [{"name": "위쪽 버프 줄", "on": true, "x1": 0.0, "y1": 0.0, "x2": 1.0, "y2": 0.07}],
            "items": [{"key": "silence", "name": "사일런스", "on": true, "thr": 70,
                       "action": null, "times": 1, "delay": 300}]}
}
```

구조를 보여 주는 예시다. 실제 기본값에서 `auto`와 `watch`의 `items`는 비어 있다. 값의 뜻은 [CONFIG.md](CONFIG.md)에 있다.

## 흐름

- **읽기:** 시작할 때 `load_cfg` → 기본값에 저장된 값 덮기 → `App.cfg`
- **쓰기:** 값 변경 또는 종료 → `App.save` → `save_cfg`가 `config.json.tmp`에 쓴 뒤 교체. 쓰는 중에 꺼져도 원래 파일이 남는다.
- **사용:** 엔진이 `App.snapshot`으로 같은 설정을 읽는다.
- 버전 번호나 형식 변환 기능은 없다. 파일이 깨졌을 때의 문제는 BUG-002에 있다.
