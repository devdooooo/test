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
 *  - 실행횟수: 턴사냥은 턴마다, 요정사냥은 [시작]으로 사냥이 시작될 때 1번
 *  - 첫사용, 마지막사용, 버전: 자동 기록
 *  - 관리자: 체크한 기기만 앱에서 관리자 모드를 열 수 있음 (새 기기는 꺼짐). 칸이 없으면 맨 끝에 자동으로 생김
 *
 * 시트 '프로필' 탭 (설치 또는 처음 사용할 때 자동 생성)
 *  - 기기코드와 앱마다 설정 프로필을 최대 3개 저장
 *  - 공유코드가 있으면 같은 앱에서 설정만 읽을 수 있음 (버튼 제외)
 *
 * 코드를 고친 뒤 다시 배포: [배포] → [배포 관리] → 연필(수정) → 버전 '새 버전' → [배포]  (주소 그대로)
 */
/** 연결할 구글 시트 (주소의 /d/ 와 /edit 사이) */
const SHEET_ID = '1sBkwpwVMyM72dyYxxagRAdwE94zftEgQqnsOhmGZdX0';
const TRIAL = 10;
const SHEET = '사용자';
const HEAD = ['기기코드', '상태', '만료일', '30일 연장', '체험턴', '실행횟수', '첫사용', '마지막사용', '버전', '메모'];
const ADMIN = '관리자';

function setup() {
  adminCol_(sheet_());
  profileLock_(() => profileSheet_(SpreadsheetApp.openById(SHEET_ID)));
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
  } else {
    const f1 = sh.getRange('F1');
    if (f1.getValue() === '총턴') f1.setValue('실행횟수');
  }
  return sh;
}

/** '관리자' 칸 번호. 없으면 맨 끝에 체크칸으로 만듦 (다른 칸과 내용은 건드리지 않음) */
function adminCol_(sh) {
  const last = Math.max(sh.getLastColumn(), HEAD.length);
  const i = sh.getRange(1, 1, 1, last).getValues()[0].findIndex(v => String(v).trim() === ADMIN);
  if (i >= 0) return i + 1;
  const col = last + 1;
  if (sh.getMaxColumns() < col) sh.insertColumnsAfter(sh.getMaxColumns(), col - sh.getMaxColumns());
  sh.getRange(1, col).setValue(ADMIN).setFontWeight('bold').setBackground('#e4f3ea');
  sh.getRange(2, col, sh.getMaxRows() - 1, 1).insertCheckboxes();
  return col;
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
      if (p.app !== 'elfats') total++;
      if (!licensed) trial++;
      sh.getRange(r, 5, 1, 2).setValues([[trial, total]]);
    } else if (p.op === 'run' && p.app === 'elfats') {
      sh.getRange(r, 6).setValue(total + 1);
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

// 프로필 저장·불러오기·공유
const PROFILE_HEAD = ['기기코드', '앱', '번호', '이름', '공유코드', '설정', '버튼', '저장시각', '버전'];
const PROFILE_CHARS = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';

function profileLock_(fn) {
  const lock = LockService.getScriptLock();
  lock.waitLock(8000);
  try {
    const result = fn();
    SpreadsheetApp.flush();
    return result;
  } finally {
    lock.releaseLock();
  }
}

function profileSheet_(ss) {
  let sh = ss.getSheetByName('프로필');
  if (!sh) {
    sh = ss.insertSheet('프로필');
    sh.getRangeList(['A:B', 'D:G', 'I:I']).setNumberFormat('@');
    sh.getRange('H:H').setNumberFormat('yyyy-mm-dd hh:mm:ss');
    sh.getRange(1, 1, 1, PROFILE_HEAD.length).setValues([PROFILE_HEAD])
      .setFontWeight('bold').setBackground('#e4f3ea');
    sh.setFrozenRows(1);
  }
  return sh;
}

function profileName_(s) {
  const name = s.replace(/[\u0000-\u001f\u007f-\u009f\u2028\u2029]/g, '')
    .trim().replace(/^[\s=+\-@']+/, '');
  return Array.from(name).slice(0, 20).join('').trim() || '프로필';
}

// 한 겹 객체만 허용하고 원본을 그대로 JSON으로 저장
function profileJson_(obj) {
  if (!obj || typeof obj !== 'object' || Array.isArray(obj)) return null;
  const keys = Object.keys(obj);
  if (keys.length > 300) return null;
  for (const key of keys) {
    if (!/^[A-Za-z0-9_]{1,40}$/.test(key)) return null;
    const v = obj[key];
    if (typeof v === 'boolean' || Number.isFinite(v)) continue;
    if (typeof v === 'string' && Array.from(v).length <= 100) continue;
    return null;
  }
  const json = JSON.stringify(obj);
  return json.length <= 20000 ? json : null;
}

// UUID의 무작위 바이트에서 5비트씩 뽑음 (32글자)
function profileShareCode_(rows) {
  const used = new Set(rows.map(r => r[4]));
  while (true) {
    const hex = Utilities.getUuid().replace(/-/g, '').slice(0, 8)
      + Utilities.getUuid().replace(/-/g, '').slice(0, 8);
    let s = '';
    for (let i = 0; i < 16; i += 2) {
      s += PROFILE_CHARS[parseInt(hex.slice(i, i + 2), 16) & 31];
    }
    const share = s.slice(0, 4) + '-' + s.slice(4);
    if (!used.has(share)) return share;
  }
}

function doPost(e) {
  try {
    let p;
    try {
      p = JSON.parse(e.postData.contents);
    } catch (_) {
      return out_({ ok: false, msg: '요청 형식이 올바르지 않아요' });
    }
    return out_(profileLock_(() => profileRequest_(p)));
  } catch (err) {
    console.error(err);
    return out_({ ok: false, msg: '서버가 바빠요. 잠시 뒤 다시 해 주세요' });
  }
}

function profileRequest_(p) {
  const fail = msg => ({ ok: false, msg });
  const invalid = '요청 형식이 올바르지 않아요';
  const missing = '프로필을 찾을 수 없어요';
  const unavailable = '공유 프로필을 찾을 수 없어요';

  if (!p || typeof p !== 'object' || Array.isArray(p)) return fail(invalid);
  const { op, app, id } = p;
  if (!['elfats', 'turnhunt'].includes(app)) return fail('지원하지 않는 앱이에요');
  if (!['profileSave', 'profileList', 'profileGet', 'profileShare',
        'profileDelete', 'profileRead'].includes(op)) return fail(invalid);

  const code = typeof p.code === 'string' ? p.code.toUpperCase().trim() : '';
  if (!/^DUDU-[A-Z0-9]{4}-[A-Z0-9]{4}$/.test(code)) return fail('기기코드를 확인해 주세요');
  if (typeof p.v !== 'string') return fail(invalid);
  const version = p.v.replace(/[^A-Za-z0-9.]/g, '').slice(0, 20);

  if (op !== 'profileList' && op !== 'profileRead') {
    if (!Number.isInteger(id) || id < (op === 'profileSave' ? 0 : 1) || id > 3) {
      return fail('프로필 번호를 확인해 주세요');
    }
  }
  if (op === 'profileShare' && typeof p.on !== 'boolean') return fail(invalid);

  let shared, buttons, share;
  if (op === 'profileSave') {
    if (typeof p.name !== 'string') return fail(invalid);
    shared = profileJson_(p.shared);
    buttons = profileJson_(p.buttons);
    if (shared === null || buttons === null) return fail('설정이나 버튼 형식을 확인해 주세요');
  }
  if (op === 'profileRead') {
    const s = typeof p.share === 'string' ? p.share.toUpperCase().replace(/[^A-Z0-9]/g, '') : '';
    if (s.length !== 8 || !Array.from(s).every(c => PROFILE_CHARS.includes(c))) {
      return fail(unavailable);
    }
    share = s.slice(0, 4) + '-' + s.slice(4);
  }

  // 기존 인증 탭은 읽기만 함
  const ss = SpreadsheetApp.openById(SHEET_ID);
  const users = ss.getSheetByName(SHEET);
  const count = users ? users.getLastRow() - 1 : 0;
  const user = count > 0 && users.getRange(2, 1, count, 2).getValues()
    .find(r => String(r[0]).toUpperCase() === code);
  if (!user) return fail('등록된 기기가 아니에요');
  if (String(user[1]).trim() === '차단') return fail('차단된 기기예요');

  const sh = profileSheet_(ss);
  const n = sh.getLastRow() - 1;
  const rows = n > 0 ? sh.getRange(2, 1, n, PROFILE_HEAD.length).getValues() : [];

  // 공유 읽기는 이름과 설정만 반환
  if (op === 'profileRead') {
    const r = rows.find(r => r[1] === app && r[4] === share);
    if (!r) return fail(unavailable);
    return { ok: true, name: r[3], shared: JSON.parse(r[5]) };
  }

  const mine = r => r[0] === code && r[1] === app;
  if (op === 'profileList') {
    const items = rows.filter(mine).map(r => ({
      id: r[2], name: r[3], savedAt: new Date(r[7]).getTime(), share: r[4] || ''
    })).sort((a, b) => a.id - b.id);
    return { ok: true, items };
  }

  const index = rows.findIndex(r => mine(r) && r[2] === id);
  const row = rows[index];
  const line = index + 2;

  if (op === 'profileSave') {
    let slot = id;
    if (id === 0) {
      slot = [1, 2, 3].find(k => !rows.some(r => mine(r) && r[2] === k));
      if (!slot) return fail('프로필은 3개까지 저장할 수 있어요');
    } else if (!row) {
      return fail(missing);
    }

    share = row ? row[4] || '' : '';
    const target = row ? line : n + 2;
    if (target > sh.getMaxRows()) sh.insertRowsAfter(sh.getMaxRows(), 1);
    const range = sh.getRange(target, 1, 1, PROFILE_HEAD.length);
    range.setNumberFormats([['@', '@', '0', '@', '@', '@', '@', 'yyyy-mm-dd hh:mm:ss', '@']]);
    range.setValues([[code, app, slot, profileName_(p.name), share, shared, buttons, new Date(), version]]);
    return { ok: true, id: slot, share };
  }

  if (!row) return fail(missing);

  if (op === 'profileGet') {
    return { ok: true, name: row[3], shared: JSON.parse(row[5]), buttons: JSON.parse(row[6]) };
  }
  if (op === 'profileShare') {
    share = p.on ? row[4] || profileShareCode_(rows) : '';
    if (share !== row[4]) sh.getRange(line, 5).setNumberFormat('@').setValue(share);
    return { ok: true, share };
  }
  if (op === 'profileDelete') {
    sh.deleteRow(line);
    return { ok: true };
  }
  return fail(invalid);
}
