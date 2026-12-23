/**
 * 혈원관리 서버 (구글 시트 + Apps Script)
 *
 * 시트는 두 가지
 *  - 관리 시트 (앱 관리자만 봄): 사용자 · 혈맹 · 메시지(기본 문구) · 혈맹 메시지(앱에서 고친 문구) · 로그_연도. setup 이 새로 만듦
 *  - 분배 시트 (혈맹마다 하나, 군주·부군주가 봄): 월별 분배 · 혈맹원 · 카오개 · 후원 · 지급기록. 링크는 관리 시트 '혈맹' 탭에 적음.
 *    기기코드·기기키·오류처럼 앱 관리자만 볼 것은 여기에 적지 않음
 *
 * 설치
 *  1. script.google.com 에서 새 프로젝트를 만들고 이 코드 전체를 붙여넣고 저장
 *  2. 함수 목록에서 setup 을 고르고 [실행] → 권한 허용 → 실행 기록에 관리 시트 주소가 나옴
 *  3. [배포] → [새 배포] → 유형 '웹 앱' → 실행: 나 / 액세스 권한: 모든 사용자 → [배포]
 *  4. 나온 웹 앱 주소(…/exec)를 GitHub 비밀 값 CLAN_SERVER 에 넣음 (빌드할 때 앱에 들어감)
 *
 * 코드를 고친 뒤: setup 실행 → [배포] → [배포 관리] → 연필 → 버전 '새 버전' → [배포]  (주소 그대로)
 *
 * 공개 저장소에는 FIRST 를 자리표시로만 둠.
 */
/** setup 이 혈맹 탭에 처음 적어 줄 혈맹. 혈맹 이름은 게임 이름 앞에 붙는 말로도 씀 */
const FIRST = { clan: '혈맹', sheet: '여기에_시트_ID' };
const ZONE = 'Asia/Seoul';

const T_USER = '사용자', T_CLAN = '혈맹', T_WORD = '메시지', T_OWN = '혈맹 메시지', T_LOG = '로그_';
const T_MEMBER = '혈맹원', T_KAOGA = '카오개', T_GIVE = '후원', T_PAY = '지급기록';
const H_USER = ['기기코드', '혈맹', '직책', '상태', '만료일', '30일 연장', '이름', '첫사용', '마지막사용', '버전', '기기키', '메모'];
const H_CLAN = ['혈맹', '분배 시트 링크', '연결', '메모'];
const H_WORD = ['종류', '문구', '설명'];
const H_OWN = ['혈맹', '종류', '문구', '바꾼 시간', '바꾼 사람'];
const H_LOG = ['시간', '혈맹', '이름', '기능', '결과', '내용', '보낸 사람', '번호'];
const H_MEMBER = ['분배표 닉네임', '게임 이름', '확인', '메모'];
const H_KAOGA = ['게임 이름', '받을 개수', '받은 개수', '남은 개수', '마지막 지급'];
const H_GIVE = ['시간', '내용', '번호'];
const H_PAY = ['시간', '월', '종류', '게임 이름', '분배표 닉네임', '금액·개수', '상태', '바뀐 시간', '준 사람', '번호'];
/** [앱에서 쓰는 이름, 종류, 처음 문구, 설명] */
const WORDS = [
  ['paid', '분배금 지급', '{대상자}님 {월} 고생 많으셨습니다', '{대상자} {월} {금액} 이 자동으로 바뀜'],
  ['kaoga', '카오개 지급', '{대상자}님 카오개 {개수}개 드렸습니다', '{대상자} {개수} 가 자동으로 바뀜'],
  ['already', '이미 받음', '{대상자}님은 이미 분배금을 받으셨습니다', ''],
  ['extra', '이미 받음 덧붙일 말', '', '비우면 붙이지 않음'],
  ['none', '대상 아님', '', '비우면 답하지 않고 무시'],
  ['give', '후원 찾을 말', '당신에게, 주었습니다', '쉼표로 나눔. 채팅 한 줄에 모두 들어 있으면 후원으로 저장']
];
const YES = '허용', NO = '비허용';
const S_HOLD = '지급중', S_DONE = '지급완료', S_CANCEL = '취소', S_CHECK = '확인필요';
const MONTH_TAB = /^(\d{2})\/(\d{1,2})월 분배$/;
/** 분배표: 명단 첫 줄과 칸 번호 */
const ROW0 = 31, C_NICK = 2, C_SUM = 9, C_PAID = 10;
const JOBS = ['요정', '기사', '법사', '군주', '다엘', '다크엘프', '용기사', '환술사', '전사', '도적', '총사', '창기사', '검사', '쉾'];

/** 지금 다루는 혈맹 {name, book} 과 요청한 사람. 요청마다 새로 정함 */
let cur_ = null, mg_ = null, who_ = '', giver_ = '';   // who_ = 관리 시트용(기기코드 포함), giver_ = 분배 시트용
function ss() { if (!cur_) throw new Error('혈맹이 정해지지 않음'); return cur_.book; }
function mg() {
  if (mg_) return mg_;
  const id = PropertiesService.getScriptProperties().getProperty('MANAGE');
  if (!id) throw new Error('setup 을 먼저 실행해 주세요');
  return mg_ = SpreadsheetApp.openById(id);
}
function use_(name, id) { cur_ = null; cur_ = { name: name.normalize('NFC'), book: SpreadsheetApp.openById(id) }; }
function sheetId_(link) { const m = /\/d\/([A-Za-z0-9_-]{20,})/.exec(link) || /^([A-Za-z0-9_-]{20,})$/.exec(String(link).trim()); return m ? m[1] : ''; }

// ---------- 준비 ----------
/** 관리 시트를 만들고 혈맹들을 연결. 다시 실행해도 있는 내용은 지우지 않음 */
function setup() {
  const props = PropertiesService.getScriptProperties();
  mg_ = null; cur_ = null;
  let blank = [];
  if (!props.getProperty('MANAGE')) {
    const b = SpreadsheetApp.create('혈원관리 관리 시트');
    b.setSpreadsheetTimeZone(ZONE);
    props.setProperty('MANAGE', b.getId());
    blank = b.getSheets();   // 새 시트에 딸려 온 빈 탭
  }
  clans_(); users_(); words_(); owns_(); log_(new Date());
  blank.forEach(s => mg().deleteSheet(s));
  trigger_(mg());
  if (!clanRows_().length && sheetId_(FIRST.sheet)) append_(clans_(), [FIRST.clan, 'https://docs.google.com/spreadsheets/d/' + FIRST.sheet + '/edit', '', '']);
  clanRows_().forEach(c => { if (connect_(c)) moveOld_(c.name); });
  console.log('관리 시트 주소: ' + mg().getUrl());
}

/** 혈맹의 분배 시트를 열어 앱용 탭을 만들고 결과를 '연결' 칸에 적음 */
function connect_(c) {
  let msg, ok = false;
  try {
    if (!c.name) return false;
    if (clanRows_().filter(x => x.name === c.name).length > 1) msg = '같은 이름의 혈맹이 있어요';
    else if (!c.id) msg = '분배 시트 링크를 넣어 주세요';
    else {
      use_(c.name, c.id);
      members_(); kaoga_(); dress_();
      syncMembers_(); trigger_(ss());
      const n = months_().length;
      ok = true;
      msg = n ? '연결됨 · 달 ' + n + '개' : "연결됨 · 달 탭이 없어요 (탭 이름 예: 26/12월 분배)";
    }
  } catch (x) { msg = '열 수 없어요. 앱 관리자에게 편집자로 공유했는지 확인해 주세요'; console.log(c.name + ': ' + x); }
  clans_().getRange(c.row, 3).setValue(msg);
  return ok;
}
/** 군주·부군주가 보기 쉽게: 상태마다 색, 금액 쉼표, 앱만 쓰는 번호 칸은 숨김 */
function dress_() {
  const p = pays_(), g = gives_();
  p.getRange(1, 1, 1, H_PAY.length).setValues([H_PAY]);
  p.getRange('A2:A').setNumberFormat('m/d hh:mm'); p.getRange('H2:H').setNumberFormat('m/d hh:mm'); p.getRange('F2:F').setNumberFormat('#,##0');
  p.hideColumns(H_PAY.length);
  const all = p.getRange('G2:G');
  p.setConditionalFormatRules([[S_DONE, '#d9ead3'], [S_HOLD, '#fff2cc'], [S_CHECK, '#f4cccc'], [S_CANCEL, '#eeeeee']]
    .map(c => SpreadsheetApp.newConditionalFormatRule().whenTextEqualTo(c[0]).setBackground(c[1]).setRanges([all]).build()));
  g.getRange('A2:A').setNumberFormat('m/d hh:mm');
  g.hideColumns(H_GIVE.length);
}
function trigger_(book) {
  if (!ScriptApp.getProjectTriggers().some(t => t.getHandlerFunction() === 'onSheetEdit' && t.getTriggerSourceId() === book.getId())) {
    ScriptApp.newTrigger('onSheetEdit').forSpreadsheet(book).onEdit().create();
  }
}

/** 예전에 분배 시트에 있던 사용자·로그 탭을 관리 시트로 옮김. 옮긴 것을 센 뒤에만 옛 탭을 지움 */
function moveOld_(clan) {
  ss().getSheets().slice().forEach(old => {
    const name = old.getName(), isUser = name === T_USER, isLog = /^로그_\d{4}$/.test(name);
    if (!isUser && !isLog) return;
    if (String(old.getRange(1, isUser ? 1 : 6).getValue()) !== (isUser ? '기기코드' : '번호')) return;
    const from = rows_(old, isUser ? 11 : 6), to = isUser ? users_() : logTab_(name), id = isUser ? 1 : H_LOG.length;
    const ids = () => { const m = {}; rows_(to, id).forEach(r => { m[String(r[id - 1])] = 1; }); return m; };
    const have = ids();
    const add = from.filter(r => r[isUser ? 0 : 5] !== '' && !have[String(r[isUser ? 0 : 5])])
      .map(r => isUser ? [r[0], clan, '', NO, r[2], false, txt_(r[4]), r[5], r[6], r[7], r[9], txt_(r[10])] : [r[0], clan, txt_(r[1]), txt_(r[2]), txt_(r[3]), txt_(r[4]), '', r[5]]);
    if (add.length) {
      const at = to.getLastRow() + 1;
      to.getRange(at, 1, add.length, add[0].length).setValues(add);
      if (isUser) to.getRange(at, 6, add.length, 1).insertCheckboxes();
    }
    SpreadsheetApp.flush();
    const now = ids();
    if (from.every(r => r[isUser ? 0 : 5] === '' || now[String(r[isUser ? 0 : 5])])) ss().deleteSheet(old);
  });
}

function tab_(name, head, init, book) {
  book = book || ss();
  let sh = book.getSheetByName(name);
  if (sh) return sh;
  sh = book.insertSheet(name, book.getSheets().length);
  sh.getRange(1, 1, 1, head.length).setValues([head]).setFontWeight('bold').setBackground('#f3e3e3');
  sh.setFrozenRows(1);
  if (init) init(sh);
  return sh;
}
const TIME = 'yyyy-mm-dd hh:mm:ss';
function list_(sh, a1, values) { sh.getRange(a1).setDataValidation(SpreadsheetApp.newDataValidation().requireValueInList(values).build()); }
function users_() {
  return tab_(T_USER, H_USER, sh => {
    sh.getRange('B2:B500').setDataValidation(SpreadsheetApp.newDataValidation().requireValueInRange(clans_().getRange('A2:A200')).build());
    list_(sh, 'C2:C500', ['군주', '부군주', '관리자']);
    list_(sh, 'D2:D500', [NO, YES]);
    sh.getRange('E2:E500').setNumberFormat('yyyy-mm-dd');
    sh.getRange('H2:I500').setNumberFormat(TIME);
    sh.setColumnWidth(1, 150);
  }, mg());
}
function clans_() { return tab_(T_CLAN, H_CLAN, sh => { sh.getRange('A2:B200').setNumberFormat('@'); sh.setColumnWidth(2, 420); sh.setColumnWidth(3, 320); }, mg()); }
function words_() {
  return tab_(T_WORD, H_WORD, sh => {
    sh.getRange('B2:B50').setNumberFormat('@');
    sh.getRange(2, 1, WORDS.length, 3).setValues(WORDS.map(w => w.slice(1)));
    sh.setColumnWidth(1, 150); sh.setColumnWidth(2, 420); sh.setColumnWidth(3, 420);
  }, mg());
}
function clanRows_() { return rows_(clans_(), 2).map((r, i) => ({ row: i + 2, name: String(r[0]).trim(), id: sheetId_(r[1]) })).filter(c => c.name); }
function owns_() { return tab_(T_OWN, H_OWN, sh => { sh.getRange('A2:C1000').setNumberFormat('@'); sh.getRange('D2:D1000').setNumberFormat(TIME); sh.setColumnWidth(3, 420); }, mg()); }
/** 혈맹이 쓸 문구 {words, own}. own = 앱에서 고친 것. 없으면 메시지 탭의 기본 문구 */
function wordMap_(clan) {
  const base = {}, mine = {}, words = {}, own = [];
  rows_(words_(), 2).forEach(r => { base[String(r[0]).trim()] = String(r[1]).trim().slice(0, 100); });
  rows_(owns_(), 3).forEach(r => { if (String(r[0]).trim() === clan) mine[String(r[1]).trim()] = String(r[2]).trim().slice(0, 100); });
  WORDS.forEach(w => {
    if (w[1] in mine) own.push(w[0]);
    words[w[0]] = w[1] in mine ? mine[w[1]] : w[1] in base ? base[w[1]] : w[2];
  });
  return { words: words, own: own };
}
/** 앱에서 문구 고치기. text 가 없으면 기본으로 되돌림 */
function setWord_(p, clan, now) {
  const w = WORDS.filter(x => x[0] === p.k)[0];
  if (!w) return { ok: false, msg: '모르는 문구' };
  const sh = owns_(), i = rows_(sh, 2).findIndex(r => String(r[0]).trim() === clan && String(r[1]).trim() === w[1]);
  if (typeof p.text !== 'string') { if (i >= 0) sh.deleteRow(i + 2); }
  else {
    const t = p.text.replace(/\s+/g, ' ').trim();
    if (t.length > 100) return { ok: false, msg: '100자까지 쓸 수 있어요' };
    if (p.k === 'give' && !t.replace(/[,\s]/g, '')) return { ok: false, msg: '찾을 말을 적어 주세요' };
    const row = [clan, w[1], txt_(t), now, who_];
    if (i >= 0) sh.getRange(i + 2, 1, 1, row.length).setValues([row]); else append_(sh, row);
  }
  return Object.assign({ ok: true }, wordMap_(clan));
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
function log_(d) { return logTab_(T_LOG + Utilities.formatDate(d, ZONE, 'yyyy')); }
function logTab_(name) { return tab_(name, H_LOG, sh => { sh.getRange('A2:A1000').setNumberFormat(TIME); sh.setColumnWidth(1, 150); sh.setColumnWidth(6, 500); }, mg()); }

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
  const clan = parts.filter(p => p.indexOf(cur_.name) === 0 && p.length > cur_.name.length);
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
      const day = d => Utilities.formatDate(d, ZONE, 'yyyyMMdd');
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
function reserve_(p, now) {
  const old = payRows_().filter(r => r.id === p.id)[0];
  if (old) return old.state === S_HOLD ? { type: 'pay', kind: old.kind, tab: old.month, month: monthName_(old.month), n: old.n, name: old.name } : { type: 'unsure', why: '이미 끝난 지급' };
  const d = decide_(p, now);
  if (d.type !== 'pay') return d;
  if (d.kind !== p.kind || d.n !== Number(p.n) || (d.tab || '') !== (p.tab || '')) return { type: 'unsure', why: '시트 값이 바뀜' };
  append_(pays_(), [now, d.tab || '', d.kind, txt_(d.name), txt_(d.nick), d.n, S_HOLD, now, giver_, p.id]);
  return d;
}

/** 지급 결과. result: done / cancel / check. 여러 번 보내도 한 번만 반영 */
function finish_(p, now) {
  const to = { done: S_DONE, cancel: S_CANCEL, check: S_CHECK }[p.result];
  if (!to) return { ok: false, msg: 'bad result' };
  const r = payRows_().filter(x => x.id === p.id)[0];
  if (!r) {
    // 예약 응답을 못 받고 취소한 경우: 늦게 도착한 예약이 살아나지 않게 자리만 남김
    append_(pays_(), [now, '', txt_(p.kind), txt_(p.name), '', 0, to === S_CANCEL ? S_CANCEL : S_CHECK, now, giver_, p.id]);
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
    put(log_(at), H_LOG.length, H_LOG.length, x => [at, cur_.name, txt_(x.name), txt_(x.func), txt_(x.result), txt_(x.text), who_, x.id])(it);
  });
}

// ---------- 인증 ----------
/** 처음 온 기기는 '비허용'으로 적힘. 앱 관리자가 혈맹을 정하고 '허용'으로 바꿔야 쓸 수 있음 */
function auth_(p, now) {
  const code = String(p.code || '').toUpperCase().trim(), key = String(p.key || '');
  if (!/^CLAN-[A-Z0-9]{4}-[A-Z0-9]{4}$/.test(code) || !/^[a-f0-9]{64}$/.test(key)) return { ok: false, state: '오류' };
  const sh = users_(), all = rows_(sh, H_USER.length);
  const i = all.findIndex(r => String(r[0]).toUpperCase().trim() === code);
  if (i < 0) {
    // 모르는 기기가 끝없이 쌓이지 않게. 가득 차면 관리자가 코드를 직접 적으면 됨
    if (all.filter(r => r[0] !== '' && r[3] !== YES).length < 200) {
      const at = sh.getLastRow() + 1;
      sh.getRange(at, 1, 1, H_USER.length).setValues([[code, '', '', NO, '', false, '', now, now, txt_(p.v), key, '']]);
      sh.getRange(at, 6).insertCheckboxes();
    }
    return { ok: false, state: NO };
  }
  const r = all[i], row = i + 2;
  if (!r[10]) sh.getRange(row, 11).setValue(key);         // 관리자가 코드만 먼저 적어 둔 경우
  else if (String(r[10]) !== key) return { ok: false, state: '기기키 다름' };
  sh.getRange(row, 9, 1, 2).setValues([[now, txt_(p.v)]]);
  const exp = r[4] instanceof Date ? r[4] : null;
  const end = exp ? Utilities.formatDate(exp, ZONE, 'yyyyMMdd') : '';
  const over = r[4] !== '' && (!exp || Utilities.formatDate(now, ZONE, 'yyyyMMdd') > end);
  const mine = clanRows_().filter(c => c.name === String(r[1]).trim());
  const state = r[3] !== YES ? NO : over ? '만료' : mine.length !== 1 ? '혈맹 없음' : YES;
  giver_ = [String(r[2]).trim(), String(r[6]).trim()].filter(x => x).join(' ') || '담당자';
  who_ = giver_ + ' ' + code;
  return { ok: state === YES, state: state, expiry: end, clan: mine.length === 1 ? mine[0].name : '', role: String(r[2]).trim(), sheet: mine.length === 1 ? mine[0].id : '' };
}

// ---------- 요청 ----------
function doPost(e) {
  let p;
  try { p = JSON.parse(e.postData.contents); } catch (x) { return out_({ ok: false, msg: 'bad json' }); }
  const lock = LockService.getScriptLock();
  if (!lock.tryLock(15000)) return out_({ ok: false, msg: 'busy' });
  try {
    cur_ = null; mg_ = null; who_ = ''; giver_ = '';
    const now = new Date();
    try { mg(); } catch (x) { return out_({ ok: false, msg: '서버 준비가 끝나지 않았어요 (setup 실행)' }); }
    const a = auth_(p, now), id = a.sheet;
    delete a.sheet;
    a.now = now.getTime();
    if (p.op === 'check') { if (a.ok) Object.assign(a, wordMap_(a.clan)); return out_(a); }
    if (!a.ok) return out_({ ok: false, auth: a.state, msg: '인증 필요' });
    if (p.op === 'word') return out_(setWord_(p, a.clan, now));
    try { if (!id) throw new Error('링크 없음'); use_(a.clan, id); } catch (x) { return out_({ ok: false, msg: '분배 시트를 열 수 없어요. 앱 관리자에게 알려 주세요' }); }
    if (p.op === 'months') { syncMembers_(); return out_({ ok: true, months: monthList_() }); }
    if (p.op === 'log') { addLog_((p.items || []).slice(0, 50)); return out_({ ok: true }); }
    if (p.op === 'find') return out_({ ok: true, d: decide_(p, now) });
    if (!/^[A-Za-z0-9-]{8,64}$/.test(String(p.id || ''))) return out_({ ok: false, msg: 'bad id' });
    if (p.op === 'reserve') return out_({ ok: true, d: reserve_(p, now) });
    if (p.op === 'finish') return out_(finish_(p, now));
    return out_({ ok: false, msg: 'bad op' });
  } finally {
    SpreadsheetApp.flush();   // 다음 요청이 방금 적은 '지급중'을 꼭 보게 잠금을 풀기 전에 저장
    lock.releaseLock();
  }
}
function doGet() { return out_({ ok: true, app: 'clan' }); }
function out_(o) { return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON); }

// ---------- 시트에서 직접 고칠 때 ----------
function onSheetEdit(e) {
  const lock = LockService.getScriptLock();
  lock.waitLock(30000);
  try { edited_(e); SpreadsheetApp.flush(); } finally { lock.releaseLock(); }
}
function edited_(e) {
  mg_ = null; cur_ = null; who_ = '시트에서 직접';
  const rg = e.range, sh = rg.getSheet(), name = sh.getName(), row = rg.getRow(), book = sh.getParent().getId();
  if (book === mg().getId()) {
    // 혈맹 이름이나 링크를 넣으면 바로 연결해 보고 결과를 적음
    if (name === T_CLAN && rg.getColumn() <= 2) {
      const list = clanRows_().filter(c => c.row >= row && c.row < row + rg.getNumRows());
      list.forEach(connect_);
    }
    // 30일 연장 체크 → 만료일 +30일
    if (name === T_USER && row >= 2 && rg.getNumRows() === 1 && rg.getNumColumns() === 1 && rg.getColumn() === 6 && String(e.value).toUpperCase() === 'TRUE') {
      const cell = sh.getRange(row, 5), cur = cell.getValue();
      const today = new Date(); today.setHours(0, 0, 0, 0);
      const base = cur instanceof Date && cur > today ? new Date(cur) : today;
      base.setDate(base.getDate() + 30);
      cell.setValue(base);
      rg.setValue(false);
    }
    return;
  }
  // 분배 시트: 확인필요 → 지급완료 로 직접 바꾸면 분배표·카오개에도 반영
  if (name !== T_PAY || row < 2 || rg.getNumRows() !== 1 || rg.getNumColumns() !== 1 || rg.getColumn() !== 7) return;
  if (e.value !== S_DONE || (e.oldValue !== S_CHECK && e.oldValue !== S_HOLD)) return;
  const c = clanRows_().filter(x => x.id === book)[0];
  if (!c) return;
  use_(c.name, c.id);
  const r = payRows_().filter(x => x.row === row)[0], now = new Date();
  sh.getRange(row, 8).setValue(now);
  if (r && r.n > 0) settle_(r, now);
}
