/**
 * 혈원관리 서버 (구글 시트 + Apps Script)
 *
 * 설치
 *  1. https://script.google.com/home/projects/create 열기
 *  2. 원래 코드를 지우고 이 코드 전체를 붙여넣고 저장
 *  3. 함수 목록에서 setup 을 고르고 [실행] → 권한 허용 → 시트에 탭이 생김
 *  4. [배포] → [새 배포] → 유형 '웹 앱' → 실행: 나 / 액세스 권한: 모든 사용자 → [배포]
 *  5. 나온 웹 앱 주소(…/exec)를 앱 [서버 주소]에 붙여넣기
 *
 * 코드를 고친 뒤: [배포] → [배포 관리] → 연필 → 버전 '새 버전' → [배포]  (주소 그대로)
 *
 * 공개 저장소에는 SHEET_ID 와 CLAN 을 자리표시로만 둠.
 */
const SHEET_ID = '여기에_시트_ID';
/** 혈맹원 이름 앞에 붙는 말. 분배표 닉네임에서 게임 이름을 추릴 때 씀 */
const CLAN = '혈맹';

const T_USER = '사용자', T_MEMBER = '혈맹원', T_KAOGA = '카오개', T_GIVE = '후원', T_PAY = '지급기록', T_LOG = '로그_';
const H_USER = ['기기코드', '상태', '만료일', '30일 연장', '이름', '첫사용', '마지막사용', '버전', '관리자', '기기키', '메모'];
const H_MEMBER = ['분배표 닉네임', '게임 이름', '확인', '메모'];
const H_KAOGA = ['게임 이름', '받을 개수', '받은 개수', '남은 개수', '마지막 지급'];
const H_GIVE = ['시간', '내용', '번호'];
const H_PAY = ['시간', '월', '종류', '게임 이름', '분배표 닉네임', '금액·개수', '상태', '바뀐 시간', '기기코드', '번호'];
const H_LOG = ['시간', '이름', '기능', '결과', '내용', '번호'];
const S_HOLD = '지급중', S_DONE = '지급완료', S_CANCEL = '취소', S_CHECK = '확인필요';
const MONTH_TAB = /^(\d{2})\/(\d{1,2})월 분배$/;
/** 분배표: 명단 첫 줄과 칸 번호 */
const ROW0 = 31, C_NICK = 2, C_SUM = 9, C_PAID = 10;
const JOBS = ['요정', '기사', '법사', '군주', '다엘', '다크엘프', '용기사', '환술사', '전사', '도적', '총사', '창기사', '검사', '쉾'];

let ss_ = null;
function ss() { return ss_ || (ss_ = SpreadsheetApp.openById(SHEET_ID)); }

// ---------- 준비 ----------
/** 탭 만들기. 다시 실행해도 있는 내용은 지우지 않고, 새로 들어온 혈맹원만 더함 */
function setup() {
  users_(); members_(); kaoga_(); gives_(); pays_(); log_(new Date());
  syncMembers_();
  if (!ScriptApp.getProjectTriggers().some(t => t.getHandlerFunction() === 'onSheetEdit')) {
    ScriptApp.newTrigger('onSheetEdit').forSpreadsheet(SHEET_ID).onEdit().create();
  }
}

function tab_(name, head, init) {
  let sh = ss().getSheetByName(name);
  if (sh) return sh;
  sh = ss().insertSheet(name, ss().getSheets().length);
  sh.getRange(1, 1, 1, head.length).setValues([head]).setFontWeight('bold').setBackground('#f3e3e3');
  sh.setFrozenRows(1);
  if (init) init(sh);
  return sh;
}
const TIME = 'yyyy-mm-dd hh:mm:ss';
function list_(sh, a1, values) { sh.getRange(a1).setDataValidation(SpreadsheetApp.newDataValidation().requireValueInList(values).build()); }
function users_() {
  return tab_(T_USER, H_USER, sh => {
    list_(sh, 'B2:B500', ['대기', '허용', '차단']);
    sh.getRange('C2:C500').setNumberFormat('yyyy-mm-dd');
    sh.getRange('F2:G500').setNumberFormat(TIME);
    sh.setColumnWidth(1, 150);
  });
}
function members_() { return tab_(T_MEMBER, H_MEMBER, sh => { sh.getRange('A2:B1000').setNumberFormat('@'); sh.setColumnWidth(1, 200); sh.setColumnWidth(2, 140); }); }
function kaoga_() { return tab_(T_KAOGA, H_KAOGA, sh => { sh.getRange('A2:A1000').setNumberFormat('@'); sh.getRange('E2:E1000').setNumberFormat(TIME); }); }
function gives_() { return tab_(T_GIVE, H_GIVE, sh => { sh.getRange('A2:A1000').setNumberFormat(TIME); sh.setColumnWidth(1, 150); sh.setColumnWidth(2, 500); }); }
function pays_() {
  return tab_(T_PAY, H_PAY, sh => {
    list_(sh, 'G2:G1000', [S_HOLD, S_DONE, S_CANCEL, S_CHECK]);
    sh.getRange('B2:B1000').setNumberFormat('@');
    sh.setColumnWidth(1, 150);
  });
}
/** 로그는 해마다 새 탭. 지우지 않음 */
function log_(d) {
  const y = Utilities.formatDate(d, zone_(), 'yyyy');
  return tab_(T_LOG + y, H_LOG, sh => { sh.setColumnWidth(1, 150); sh.setColumnWidth(5, 500); });
}
function zone_() { return ss().getSpreadsheetTimeZone(); }

/** '='·'+' 로 시작하는 글자가 계산식이 되지 않게 */
function txt_(s) { s = String(s == null ? '' : s).slice(0, 500); return /^[=+\-]/.test(s) ? "'" + s : s; }
function rows_(sh, width) { const n = sh.getLastRow() - 1; return n < 1 ? [] : sh.getRange(2, 1, n, width).getValues(); }
function append_(sh, row) { sh.getRange(sh.getLastRow() + 1, 1, 1, row.length).setValues([row]); }

// ---------- 이름 ----------
function norm_(s) { return String(s == null ? '' : s).normalize('NFC').replace(/\s+/g, '').toLowerCase(); }

/** '요정/혈맹가람/77' → '혈맹가람'. 하나로 정할 수 없으면 '' (관리자가 직접 적음) */
function guess_(nick) {
  const parts = String(nick).normalize('NFC').replace(/\(.*?\)/g, ' ').split(/[\/\s]+/)
    .filter(p => p && !/^\d+$/.test(p) && JOBS.indexOf(p) < 0);
  const clan = parts.filter(p => p.indexOf(CLAN) === 0 && p.length > CLAN.length);
  return clan.length === 1 ? clan[0] : '';
}

/** 글자 하나만 다름 (바뀜·빠짐·더해짐) */
function near_(a, b) {
  if (a === b || Math.abs(a.length - b.length) > 1) return a === b;
  let i = 0; while (i < a.length && i < b.length && a[i] === b[i]) i++;
  const x = a.slice(i), y = b.slice(i);
  return x.slice(1) === y.slice(1) || x === y.slice(1) || x.slice(1) === y;
}

function months_() {
  return ss().getSheets().map(s => s.getName()).filter(n => MONTH_TAB.test(n))
    .sort((a, b) => { const f = n => { const m = MONTH_TAB.exec(n); return m[1] * 100 + Number(m[2]); }; return f(b) - f(a); });
}
/** 앱에서 고를 달 목록: 아직 안 준 사람 수와 총액, 게임 이름을 몰라서 못 주는 사람 수 */
function monthList_() {
  const map = memberMap_(), led = payRows_().filter(r => r.kind === '분배금' && r.state !== S_CANCEL);
  return months_().map(tab => {
    const left = roster_(tab, map).filter(r => !r.paid && r.sum > 0 && !led.some(x => x.month === tab && x.nick === r.nick));
    return { tab: tab, people: left.length, sum: left.reduce((a, r) => a + r.sum, 0), noName: left.filter(r => !norm_(r.name)).length };
  });
}
function monthName_(tab) { const m = MONTH_TAB.exec(tab); return m ? Number(m[2]) + '월' : ''; }

function syncMembers_() {
  const sh = members_(), have = {};
  rows_(sh, 2).forEach(r => { have[String(r[0]).trim()] = 1; });
  const add = [];
  months_().forEach(t => roster_(t, null).forEach(r => {
    if (have[r.nick]) return;
    have[r.nick] = 1;
    const g = guess_(r.nick);
    add.push([txt_(r.nick), g, g ? '' : '게임 이름을 적어 주세요', '']);
  }));
  if (add.length) sh.getRange(sh.getLastRow() + 1, 1, add.length, 4).setValues(add);
  // 카오개 탭에 이름만 채워 둠 → 관리자는 받을 개수만 적음
  const ks = kaoga_(), kh = {};
  rows_(ks, 1).forEach(r => { kh[norm_(r[0])] = 1; });
  const names = [];
  rows_(sh, 2).forEach(r => { const k = norm_(r[1]); if (k && !kh[k]) { kh[k] = 1; names.push(String(r[1]).trim()); } });
  if (names.length) {
    const at = ks.getLastRow() + 1;
    ks.getRange(at, 1, names.length, 4).setValues(names.map((n, i) => [n, '', 0, `=IF(B${at + i}="","",MAX(0,B${at + i}-C${at + i}))`]));
  }
}

/** 분배표 명단 [{row, nick, name, sum, paid}]. map = 혈맹원 탭의 닉네임 → 게임 이름 */
function roster_(tab, map) {
  const sh = ss().getSheetByName(tab);
  if (!sh || !MONTH_TAB.test(tab)) return [];
  const n = sh.getLastRow() - ROW0 + 1;
  if (n < 1) return [];
  return sh.getRange(ROW0, 1, n, C_PAID).getValues().map((v, i) => {
    const nick = String(v[C_NICK - 1]).trim();
    return { row: ROW0 + i, nick: nick, name: map && nick in map ? map[nick] : guess_(nick), sum: Number(v[C_SUM - 1]) || 0, paid: v[C_PAID - 1] === true };
  }).filter(r => r.nick);
}
function memberMap_() { const m = {}; rows_(members_(), 2).forEach(r => { m[String(r[0]).trim()] = String(r[1]).trim(); }); return m; }

function payRows_() {
  return rows_(pays_(), H_PAY.length).map((v, i) => ({ row: i + 2, at: v[0], month: String(v[1]), kind: v[2], name: String(v[3]), nick: String(v[4]), n: Number(v[5]) || 0, state: v[6], id: String(v[9]) }));
}

// ---------- 누구에게 무엇을 줄지 ----------
/**
 * type: pay(줄 것 있음) / already(이미 받음) / none(대상 아님) / unsure(확인 필요 → 주지 않음)
 * p = {name, months, pay, kaoga, per, item, maxOnce, maxDay}
 */
function decide_(p, now) {
  const key = norm_(p.name);
  if (!key) return { type: 'unsure', why: '이름을 못 읽음' };
  const pays = payRows_().filter(r => norm_(r.name) === key);
  const map = memberMap_();
  const all = [];
  let already = null;

  if (p.pay) {
    // 고른 달 중 오래된 달부터, 교환 한 번에 한 달씩
    const exist = months_(), tabs = exist.filter(t => (p.months || []).indexOf(t) >= 0).reverse();
    if (!tabs.length || tabs.length !== p.months.length) return { type: 'unsure', why: '고른 달을 시트에서 찾을 수 없음' };
    const led = pays.filter(x => x.kind === '분배금' && x.state !== S_CANCEL);
    if (led.some(x => x.state !== S_DONE)) return { type: 'unsure', why: '지난 지급이 확인필요 상태' };
    for (const tab of tabs) {
      const list = roster_(tab, map);
      list.forEach(r => all.push(norm_(r.name)));
      const hit = list.filter(r => norm_(r.name) === key);
      if (hit.length > 1) return { type: 'unsure', why: monthName_(tab) + '에 같은 이름이 ' + hit.length + '줄 있음' };
      if (!hit.length) continue;
      const r = hit[0];
      if (r.paid || led.some(x => x.month === tab)) { already = { type: 'already', kind: '분배금', month: monthName_(tab) }; continue; }
      if (!(r.sum > 0)) continue;
      if (!Number.isInteger(r.sum)) return { type: 'unsure', why: '금액이 정수가 아님' };
      if (!(r.sum <= Number(p.maxOnce))) return { type: 'unsure', why: '1회 한도 초과 ' + r.sum };
      const day = d => Utilities.formatDate(d, zone_(), 'yyyyMMdd');
      const used = payRows_().filter(x => x.kind === '분배금' && x.state !== S_CANCEL && x.at instanceof Date && day(x.at) === day(now)).reduce((a, x) => a + x.n, 0);
      if (!(used + r.sum <= Number(p.maxDay))) return { type: 'unsure', why: '하루 한도 초과' };
      return { type: 'pay', kind: '분배금', tab: tab, month: monthName_(tab), n: r.sum, name: r.name, nick: r.nick };
    }
  }
  if (p.kaoga) {
    const list = rows_(kaoga_(), 4).filter(r => norm_(r[0]));
    list.forEach(r => all.push(norm_(r[0])));
    const hit = list.filter(r => norm_(r[0]) === key);
    if (hit.length > 1) return { type: 'unsure', why: '카오개 탭에 같은 이름이 있음' };
    if (hit.length === 1) {
      if (pays.some(x => x.kind === '카오개' && (x.state === S_HOLD || x.state === S_CHECK))) return { type: 'unsure', why: '지난 카오개 지급이 확인필요 상태' };
      const want = Math.floor(Number(hit[0][1]) || 0), left = want - (Number(hit[0][2]) || 0);
      const n = Math.min(left, Number(p.per) === 2 ? 2 : 1);
      if (n > 0) return { type: 'pay', kind: '카오개', month: '', n: n, name: String(hit[0][0]).trim(), nick: '' };
      if (want > 0 && !already) already = { type: 'already', kind: '카오개', month: '' };
    }
  }
  if (already) return already;
  if (all.indexOf(key) < 0 && all.some(n => n && near_(n, key))) return { type: 'unsure', why: '비슷한 이름이 있음' };
  return { type: 'none' };
}

/** 주기 직전에 '지급중'으로 적음. 여기서 한 번 더 확인하므로 두 번 주지 않음 */
function reserve_(p, code, now) {
  const old = payRows_().filter(r => r.id === p.id)[0];
  if (old) return old.state === S_HOLD ? { type: 'pay', kind: old.kind, tab: old.month, month: monthName_(old.month), n: old.n, name: old.name } : { type: 'unsure', why: '이미 끝난 지급' };
  const d = decide_(p, now);
  if (d.type !== 'pay') return d;
  if (d.kind !== p.kind || d.n !== Number(p.n) || (d.tab || '') !== (p.tab || '')) return { type: 'unsure', why: '시트 값이 바뀜' };
  append_(pays_(), [now, d.tab || '', d.kind, txt_(d.name), txt_(d.nick), d.n, S_HOLD, now, code, p.id]);
  return d;
}

/** 지급 결과. result: done / cancel / check. 여러 번 보내도 한 번만 반영 */
function finish_(p, code, now) {
  const to = { done: S_DONE, cancel: S_CANCEL, check: S_CHECK }[p.result];
  if (!to) return { ok: false, msg: 'bad result' };
  const r = payRows_().filter(x => x.id === p.id)[0];
  if (!r) {
    // 예약 응답을 못 받고 취소한 경우: 늦게 도착한 예약이 살아나지 않게 자리만 남김
    append_(pays_(), [now, '', txt_(p.kind), txt_(p.name), '', 0, to === S_CANCEL ? S_CANCEL : S_CHECK, now, code, p.id]);
    return { ok: true };
  }
  if (r.state !== S_HOLD) return { ok: true };
  pays_().getRange(r.row, 7, 1, 2).setValues([[to, now]]);
  if (to === S_DONE) settle_(r, now);
  const what = r.kind === '분배금' ? monthName_(r.month) + ' ' + String(r.n).replace(/\B(?=(\d{3})+$)/g, ',') : r.n + '개';
  addLog_([{ id: p.id + ':' + p.result, at: now.getTime(), name: r.name, func: r.kind, result: to === S_DONE ? '지급' : to, text: what + (p.why ? ' · ' + p.why : '') }]);
  return { ok: true };
}

/** 지급완료 → 분배표 체크 또는 카오개 받은 개수 */
function settle_(r, now) {
  if (r.kind === '분배금') {
    const hit = roster_(r.month, null).filter(x => x.nick === r.nick);
    if (hit.length === 1) ss().getSheetByName(r.month).getRange(hit[0].row, C_PAID).setValue(true);
  } else {
    const sh = kaoga_(), i = rows_(sh, 1).findIndex(v => norm_(v[0]) === norm_(r.name));
    if (i >= 0) {
      const c = sh.getRange(i + 2, 3);
      c.setValue((Number(c.getValue()) || 0) + r.n);
      sh.getRange(i + 2, 5).setValue(now);
    }
  }
}

function addLog_(items) {
  const seen = {};
  const put = (sh, width, idCol, make) => it => {
    const k = sh.getName();
    if (!seen[k]) {
      seen[k] = {};
      const last = sh.getLastRow(), from = Math.max(2, last - 1999);
      if (last >= from) sh.getRange(from, idCol, last - from + 1, 1).getValues().forEach(v => { seen[k][String(v[0])] = 1; });
    }
    if (seen[k][it.id]) return;
    seen[k][it.id] = 1;
    append_(sh, make(it));
  };
  items.forEach(it => {
    const at = new Date(Number(it.at) || Date.now());
    if (it.func === '후원') put(gives_(), 3, 3, x => [at, txt_(x.text), x.id])(it);
    put(log_(at), 6, 6, x => [at, txt_(x.name), txt_(x.func), txt_(x.result), txt_(x.text), x.id])(it);
  });
}

// ---------- 인증 ----------
/** 처음 온 기기는 '대기'로 적힘. 관리자가 '허용'으로 바꿔야 쓸 수 있음 */
function auth_(p, now) {
  const code = String(p.code || '').toUpperCase().trim(), key = String(p.key || '');
  if (!/^CLAN-[A-Z0-9]{4}-[A-Z0-9]{4}$/.test(code) || !/^[a-f0-9]{64}$/.test(key)) return { ok: false, state: '오류' };
  const sh = users_(), all = rows_(sh, H_USER.length);
  let i = all.findIndex(r => String(r[0]).toUpperCase() === code);
  if (i < 0) {
    if (all.filter(r => r[1] === '대기').length >= 100) return { ok: false, state: '대기' };
    const at = sh.getLastRow() + 1;
    sh.getRange(at, 1, 1, H_USER.length).setValues([[code, '대기', '', false, txt_(p.who), now, now, txt_(p.v), false, key, '']]);
    sh.getRange(at, 4).insertCheckboxes(); sh.getRange(at, 9).insertCheckboxes();
    return { ok: false, state: '대기' };
  }
  const r = all[i], row = i + 2;
  if (!r[9]) sh.getRange(row, 10).setValue(key);         // 관리자가 코드만 먼저 적어 둔 경우
  else if (String(r[9]) !== key) return { ok: false, state: '기기키 다름' };
  sh.getRange(row, 7, 1, 2).setValues([[now, txt_(p.v)]]);
  const exp = r[2] instanceof Date ? r[2] : null;
  const end = exp ? Utilities.formatDate(exp, zone_(), 'yyyyMMdd') : '';
  const over = r[2] !== '' && (!exp || Utilities.formatDate(now, zone_(), 'yyyyMMdd') > end);
  const state = r[1] !== '허용' ? (r[1] === '차단' ? '차단' : '대기') : over ? '만료' : '허용';
  return { ok: state === '허용', state: state, expiry: end, admin: state === '허용' && r[8] === true };
}

// ---------- 요청 ----------
function doPost(e) {
  let p;
  try { p = JSON.parse(e.postData.contents); } catch (x) { return out_({ ok: false, msg: 'bad json' }); }
  const lock = LockService.getScriptLock();
  if (!lock.tryLock(15000)) return out_({ ok: false, msg: 'busy' });
  try {
    const now = new Date();
    const a = auth_(p, now);
    a.now = now.getTime();
    if (p.op === 'check') { if (a.ok) { syncMembers_(); a.months = monthList_(); } return out_(a); }
    if (!a.ok) return out_({ ok: false, auth: a.state, msg: '인증 필요' });
    if (!a.admin) p.pay = false;   // 분배금은 '관리자' 칸이 체크된 기기만
    const code = String(p.code).toUpperCase().trim();
    if (p.op === 'log') { addLog_((p.items || []).slice(0, 50)); return out_({ ok: true }); }
    if (p.op === 'find') return out_({ ok: true, d: decide_(p, now) });
    if (!/^[A-Za-z0-9-]{8,64}$/.test(String(p.id || ''))) return out_({ ok: false, msg: 'bad id' });
    if (p.op === 'reserve') return out_({ ok: true, d: reserve_(p, code, now) });
    if (p.op === 'finish') return out_(finish_(p, code, now));
    return out_({ ok: false, msg: 'bad op' });
  } finally {
    SpreadsheetApp.flush();
    lock.releaseLock();
  }
}
function doGet() { return out_({ ok: true, app: 'clan' }); }
function out_(o) { return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON); }

// ---------- 시트에서 직접 고칠 때 ----------
function onSheetEdit(e) {
  const rg = e.range, sh = rg.getSheet(), name = sh.getName(), row = rg.getRow();
  if (row < 2 || rg.getNumRows() !== 1 || rg.getNumColumns() !== 1) return;
  // 30일 연장 체크 → 만료일 +30일
  if (name === T_USER && rg.getColumn() === 4 && String(e.value).toUpperCase() === 'TRUE') {
    const cell = sh.getRange(row, 3), cur = cell.getValue();
    const today = new Date(); today.setHours(0, 0, 0, 0);
    const base = cur instanceof Date && cur > today ? new Date(cur) : today;
    base.setDate(base.getDate() + 30);
    cell.setValue(base);
    rg.setValue(false);
  }
  // 확인필요 → 지급완료 로 직접 바꾸면 분배표·카오개에도 반영
  if (name === T_PAY && rg.getColumn() === 7 && e.value === S_DONE && (e.oldValue === S_CHECK || e.oldValue === S_HOLD)) {
    const r = payRows_().filter(x => x.row === row)[0], now = new Date();
    sh.getRange(row, 8).setValue(now);
    if (r && r.n > 0) settle_(r, now);
  }
}
