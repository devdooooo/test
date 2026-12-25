/**
 * 두두 턴사냥 인증 서버 (구글 시트 + Apps Script)
 *
 * 설치 (휴대폰도 가능 — 크롬에서 '데스크톱 사이트'로)
 *  1. https://script.google.com/home/projects/create 열기 (새 프로젝트)
 *  2. 원래 코드를 지우고 이 코드 전체를 붙여넣고 저장 (💾)
 *  3. 위쪽 함수 목록에서 setup 을 고르고 [실행] → 권한 허용 → 시트에 '사용자' 탭이 생김
 *  4. [배포] → [새 배포] → 유형 '웹 앱' → 실행: 나 / 액세스 권한: 모든 사용자 → [배포]
 *  5. 나오는 웹 앱 URL(https://script.google.com/macros/s/…/exec)을 Claude에게 보내기
 *
 * 시트 '사용자' 탭 (앱이 처음 확인할 때 기기코드 줄이 자동으로 생김)
 *  - 상태: 허용 / 차단   → 차단하면 다음 ▶ 부터 못 씀
 *  - 만료일: 이 날짜까지 정식 사용 (비어 있으면 체험)
 *  - 30일 연장: 체크하면 만료일이 30일 늘어남 (오늘 또는 남은 만료일 기준) 후 체크 해제
 *  - 체험턴: 인증 전 쓴 턴 수 (10이 되면 체험 끝) — 0으로 고치면 체험 다시
 *  - 총턴, 첫사용, 마지막사용, 버전: 자동 기록
 *  - 관리자: 체크한 기기만 앱에서 관리자 모드를 열 수 있음 (새 기기는 꺼짐). 칸이 없으면 맨 끝에 자동으로 생김
 *  - 실행횟수: 요정사냥에서 시작 점검을 통과하고 사냥을 시작한 횟수 (한 번의 시작당 1회)
 *
 * 코드를 고친 뒤 다시 배포: [배포] → [배포 관리] → 연필(수정) → 버전 '새 버전' → [배포]  (주소 그대로)
 */
/** 연결할 구글 시트 (주소의 /d/ 와 /edit 사이) */
const SHEET_ID = '1sBkwpwVMyM72dyYxxagRAdwE94zftEgQqnsOhmGZdX0';
const TRIAL = 10;
const SHEET = '사용자';
const HEAD = ['기기코드', '상태', '만료일', '30일 연장', '체험턴', '총턴', '첫사용', '마지막사용', '버전', '메모'];
const ADMIN = '관리자';
const RUNS = '실행횟수';

function setup() {
  const sh = sheet_();
  adminCol_(sh);
  runCol_(sh);
  // '30일 연장' 체크용 트리거 (한 번만)
  if (!ScriptApp.getProjectTriggers().some(t => t.getHandlerFunction() === 'onSheetEdit')) {
    ScriptApp.newTrigger('onSheetEdit').forSpreadsheet(SHEET_ID).onEdit().create();
  }
}

function sheet_() {
  const ss = SpreadsheetApp.openById(SHEET_ID);
  let sh = ss.getSheetByName(SHEET);
  if (!sh) {
    sh = ss.insertSheet(SHEET);
    sh.appendRow(HEAD);
    sh.setFrozenRows(1);
    sh.getRange('A1:J1').setFontWeight('bold').setBackground('#e4f3ea');
    sh.getRange('B2:B1000').setDataValidation(SpreadsheetApp.newDataValidation().requireValueInList(['허용', '차단']).build());
    sh.getRange('D2:D1000').insertCheckboxes();
    sh.getRange('C2:C1000').setNumberFormat('yyyy-mm-dd');
    sh.getRange('G2:H1000').setNumberFormat('yyyy-mm-dd hh:mm');
    sh.setColumnWidth(1, 150);
  }
  return sh;
}

/** 이름으로 칸을 찾고 없으면 맨 끝에 만듦 (기존 칸과 내용은 그대로) */
function extraCol_(sh, name) {
  const last = Math.max(sh.getLastColumn(), HEAD.length);
  const i = sh.getRange(1, 1, 1, last).getValues()[0].findIndex(v => String(v).trim() === name);
  if (i >= 0) return i + 1;
  const col = last + 1;
  if (sh.getMaxColumns() < col) sh.insertColumnsAfter(sh.getMaxColumns(), col - sh.getMaxColumns());
  const cells = sh.getRange(2, col, sh.getMaxRows() - 1, 1);
  if (name === ADMIN) cells.insertCheckboxes();
  else cells.clearDataValidations().setNumberFormat('0');
  sh.getRange(1, col).setValue(name).setFontWeight('bold').setBackground('#e4f3ea');
  return col;
}

function adminCol_(sh) {
  return extraCol_(sh, ADMIN);
}

function runCol_(sh) {
  return extraCol_(sh, RUNS);
}

function doGet(e) {
  const p = (e && e.parameter) || {};
  const code = String(p.code || '').toUpperCase().trim();
  if (!/^DUDU-[A-Z0-9]{4}-[A-Z0-9]{4}$/.test(code)) return out_({ ok: false, msg: 'bad code' });
  const lock = LockService.getScriptLock();
  lock.waitLock(8000);
  try {
    const sh = sheet_();
    const ac = adminCol_(sh);
    const now = new Date();
    const codes = sh.getRange(2, 1, Math.max(sh.getLastRow() - 1, 1), 1).getValues();
    let r = -1;
    for (let i = 0; i < codes.length; i++) if (String(codes[i][0]).toUpperCase() === code) { r = i + 2; break; }
    if (r < 0) {
      // 체크박스가 1000줄까지 깔려 있어 appendRow 는 맨 아래(1001줄)에 붙음 → 첫 빈 줄에 쓰기
      const e0 = codes.findIndex(c => !String(c[0]).trim());
      r = e0 < 0 ? codes.length + 2 : e0 + 2;
      sh.getRange(r, 1, 1, HEAD.length).setValues([[code, '허용', '', false, 0, 0, now, now, p.v || '', '']]);
      sh.getRange(r, ac).insertCheckboxes().setValue(false);   // 새 기기는 관리자 아님
    }
    const row = sh.getRange(r, 1, 1, HEAD.length).getValues()[0];
    const blocked = String(row[1]) === '차단';
    const exp = row[2] instanceof Date ? row[2] : (row[2] ? new Date(row[2]) : null);
    const licensed = !!exp && !isNaN(exp) && exp.getTime() + 86400000 > now.getTime();
    let trial = Number(row[4]) || 0, total = Number(row[5]) || 0;
    if (p.op === 'turn') {
      total++;
      if (!licensed) trial++;
      sh.getRange(r, 5, 1, 2).setValues([[trial, total]]);
    }
    if (p.op === 'run' && p.app === 'elfats') {
      try {
        const cell = sh.getRange(r, runCol_(sh));
        cell.setValue((Number(cell.getValue()) || 0) + 1);
      } catch (err) {
        console.error('실행횟수 기록 실패', err);
      }
    }
    sh.getRange(r, 8, 1, 2).setValues([[now, p.v || row[8]]]);
    const admin = !blocked && sh.getRange(r, ac).getValue() === true;
    return out_({
      ok: !blocked && (licensed || trial < TRIAL),
      blocked: blocked,
      expiry: exp && !isNaN(exp) ? Utilities.formatDate(exp, Session.getScriptTimeZone(), 'yyyyMMdd') : '',
      trialLeft: Math.max(0, TRIAL - trial),
      admin: admin,
      now: now.getTime()
    });
  } finally {
    lock.releaseLock();
  }
}

/** '30일 연장' 체크 → 만료일 30일 연장 */
function onSheetEdit(e) {
  const rg = e.range, sh = rg.getSheet();
  if (sh.getName() !== SHEET || rg.getColumn() !== 4 || rg.getRow() < 2 || String(e.value).toUpperCase() !== 'TRUE') return;
  const cell = sh.getRange(rg.getRow(), 3);
  const cur = cell.getValue();
  const today = new Date(); today.setHours(0, 0, 0, 0);
  const base = (cur instanceof Date && cur > today) ? new Date(cur) : today;
  base.setDate(base.getDate() + 30);
  cell.setValue(base).setNumberFormat('yyyy-mm-dd');
  rg.setValue(false);
}

function out_(o) {
  return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON);
}
