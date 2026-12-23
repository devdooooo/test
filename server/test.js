// 시트를 흉내 내서 서버 규칙을 시험: node server/test.js
process.env.TZ = 'Asia/Seoul';
const fs = require('fs'), vm = require('vm'), assert = require('assert'), path = require('path');
class Range {
  constructor(s, r, c, h, w) { Object.assign(this, { s, r, c, h, w }); }
  getValues() { return Array.from({ length: this.h }, (_, i) => Array.from({ length: this.w }, (_, j) => this.s.get(this.r + i, this.c + j))); }
  getValue() { return this.s.get(this.r, this.c); }
  setValues(v) { assert(v.length === this.h && v[0].length === this.w, 'size'); v.forEach((x, i) => x.forEach((y, j) => this.s.set(this.r + i, this.c + j, y))); return this; }
  setValue(v) { this.s.set(this.r, this.c, v); return this; }
  getSheet() { return this.s; } getRow() { return this.r; } getColumn() { return this.c; } getNumRows() { return this.h; } getNumColumns() { return this.w; }
}
for (const k of ['setFontWeight', 'setBackground', 'setNumberFormat', 'setDataValidation', 'insertCheckboxes']) Range.prototype[k] = function () { return this; };
class Sheet {
  constructor(n, b) { this.n = n; this.d = []; this.b = b; }
  getParent() { return this.b; }
  getName() { return this.n; }
  get(r, c) { const v = (this.d[r] || [])[c]; if (typeof v === 'string' && v.startsWith('=IF(B')) return Math.max(0, this.get(r, 2) - this.get(r, 3)); return v === undefined ? '' : v; }
  set(r, c, v) { if (typeof v === 'string' && v[0] === "'") v = v.slice(1); (this.d[r] = this.d[r] || [])[c] = v; }
  getLastRow() { for (let r = this.d.length - 1; r > 0; r--) if ((this.d[r] || []).some(v => v !== '' && v !== undefined)) return r; return 0; }
  getRange(r, c, h = 1, w = 1) { if (typeof r === 'string') return new Range(this, 1, 1, 1, 1); assert(h > 0 && w > 0, 'range'); return new Range(this, r, c, h, w); }
  deleteRow(r) { this.d.splice(r, 1); } setFrozenRows() {} hideColumns(c) { this.hidden = c; } setConditionalFormatRules() {} setColumnWidth() {}
}
const books = {};
class Book {
  constructor(id) { this.id = id; this.sheets = []; books[id] = this; }
  getId() { return this.id; } getUrl() { return 'https://docs.google.com/spreadsheets/d/' + this.id; }
  getSheetByName(n) { return this.sheets.find(s => s.n === n) || null; }
  insertSheet(n) { if (this.locked) throw new Error('보기 권한'); assert(!this.getSheetByName(n), n); const s = new Sheet(n, this); this.sheets.push(s); return s; }
  deleteSheet(s) { this.sheets.splice(this.sheets.indexOf(s), 1); }
  getSheets() { return this.sheets; } setSpreadsheetTimeZone() {}
}
const SHEET_A = 'A'.repeat(44), SHEET_B = 'B'.repeat(44);
const book = new Book(SHEET_A);
const props = {}, triggers = [];
const lock = { held: false, during: null };
let clock = new Date('2026-12-23T12:00:00+09:00');
class FakeDate extends Date { constructor(...a) { a.length ? super(...a) : super(clock); } static now() { return +clock; } }
const dv = { requireValueInList() { return dv; }, requireValueInRange() { return dv; }, build() { return {}; } };
const cf = {}; for (const k of ['whenTextEqualTo', 'setBackground', 'setRanges', 'build']) cf[k] = () => cf;
const ctx = vm.createContext({
  Date: FakeDate, console, SpreadsheetApp: { openById: id => { if (!books[id]) throw new Error('권한 없음'); return books[id]; }, create: () => { const b = new Book('M'.repeat(44)); b.insertSheet('시트1'); return b; }, flush() {}, newDataValidation: () => dv, newConditionalFormatRule: () => cf },
  PropertiesService: { getScriptProperties: () => ({ getProperty: k => props[k] || null, setProperty: (k, v) => { props[k] = v; } }) },
  ScriptApp: { getProjectTriggers: () => triggers, newTrigger: f => ({ forSpreadsheet: b => ({ onEdit: () => ({ create: () => triggers.push({ getHandlerFunction: () => f, getTriggerSourceId: () => b.getId() }) }) }) }) },
  LockService: { getScriptLock: () => ({ tryLock() { if (lock.held) return false; return lock.held = true; }, waitLock() { assert(!lock.held); lock.held = true; }, releaseLock() { lock.held = false; } }) },
  ContentService: { MimeType: {}, createTextOutput: t => ({ setMimeType: () => t }) },
  Utilities: { formatDate(d, z, f) { const s = new Date(+d + 9 * 3600e3).toISOString(); const y = s.slice(0, 4), md = s.slice(5, 7) + s.slice(8, 10); return f === 'yyyy' ? y : y + md; } }
});
vm.runInContext(fs.readFileSync(path.join(__dirname, 'clan-server.gs'), 'utf8').replace('여기에_시트_ID', SHEET_A), ctx);

function month(name, rows, b = book) {
  const s = b.insertSheet(name);
  rows.forEach(([nick, sum, paid], i) => { s.set(31 + i, 2, nick); s.set(31 + i, 9, sum); s.set(31 + i, 10, !!paid); });
  for (let r = 31 + rows.length; r <= 230; r++) s.set(r, 10, false);
  return s;
}
month('분배 양식', []); month('26/9월 분배', [['혈맹옛날', 100]]);
const dec = month('26/12월 분배', [['요정/혈맹가람/77', 1050000], ['혈맹나루', 500000, true], ['요정 혈맹다솜 70', 300000], ['라온제나', 200000], ['법사/혈맹마루/도적/쉾/78', 9000000], ['기사/혈맹쌍둥/1', 10], ['법사/혈맹쌍둥/2', 10], ['요정/혈맹바다(라이프)', 390000.5]]);
// 예전 방식(분배 시트 안의 사용자·로그 탭)이 남아 있는 상태에서 시작
const oldUser = book.insertSheet('사용자'); ['기기코드', '상태', '만료일', '30일 연장', '이름', '첫사용', '마지막사용', '버전', '관리자', '기기키', '메모'].forEach((v, i) => oldUser.set(1, i + 1, v));
['CLAN-OLDD-0001', '허용', '', false, '', '', '', '0.1.0', true, 'c'.repeat(64), ''].forEach((v, i) => oldUser.set(2, i + 1, v));
const oldLog = book.insertSheet('로그_2026'); ['시간', '이름', '기능', '결과', '내용', '번호'].forEach((v, i) => oldLog.set(1, i + 1, v));
[clock, '혈맹가람', '교환', '취소', '예전 기록', 'old-1'].forEach((v, i) => oldLog.set(2, i + 1, v));
const quiet = { ...console, log() {} }; ctx.console = quiet;
ctx.setup(); ctx.setup();
const manage = books['M'.repeat(44)];

const K = 'a'.repeat(64), me = { code: 'CLAN-ABCD-EFGH', key: K, v: '0.1.0' };
const call = o => JSON.parse(ctx.doPost({ postData: { contents: JSON.stringify(Object.assign({}, me, o)) } }));
const base = { months: ['26/12월 분배'], pay: true, kaoga: true, per: 2, maxOnce: 3000000, maxDay: 1500000 };
const find = (name, o) => call(Object.assign({ op: 'find', name }, base, o)).d;
const tab = n => book.getSheetByName(n), mt = n => manage.getSheetByName(n);
const userRow = code => mt('사용자').d.findIndex(r => r && r[1] === code);
const allow = (code, clan, role) => { const r = userRow(code); mt('사용자').set(r, 2, clan); mt('사용자').set(r, 3, role); mt('사용자').set(r, 4, '허용'); return r; };
let n = 0; const ok = (name, f) => { f(); n++; console.log('  ok', name); };

ok('setup: 관리 시트가 따로 생기고 예전 사용자·로그 탭을 옮김', () => {
  assert.deepEqual(manage.sheets.map(s => s.n).sort(), ['로그_2026', '메시지', '사용자', '혈맹', '혈맹 메시지']);
  assert.equal(tab('사용자'), null); assert.equal(tab('로그_2026'), null);
  assert.equal(mt('사용자').get(2, 1), 'CLAN-OLDD-0001'); assert.equal(mt('사용자').get(2, 4), '비허용'); assert.equal(mt('사용자').get(3, 1), '');
  assert.equal(mt('로그_2026').get(2, 6), '예전 기록'); assert.equal(mt('로그_2026').get(2, 2), '혈맹'); assert.equal(mt('로그_2026').getLastRow(), 2);
  assert.equal(mt('혈맹').getLastRow(), 2); assert.equal(mt('혈맹').get(2, 3), '연결됨 · 달 2개'); assert.equal(triggers.length, 2);
});
ok('기본은 비허용. 혈맹까지 정해야 열림', () => {
  assert.equal(call({ op: 'check' }).state, '비허용'); assert.equal(call({ op: 'check' }).words, undefined);
  for (const op of ['months', 'find', 'reserve', 'finish', 'log', 'word']) assert.equal(call({ op, name: '혈맹가람', id: 'tx-000000' }).ok, false);
  const r = userRow(me.code); assert.equal(mt('사용자').get(r, 4), '비허용');
  mt('사용자').set(r, 4, '허용'); assert.equal(call({ op: 'check' }).state, '혈맹 없음');
  allow(me.code, '혈맹', '군주');
  const a = call({ op: 'check' }); assert(a.ok); assert.deepEqual([a.clan, a.role, a.sheet, a.months], ['혈맹', '군주', undefined, undefined]);
  assert.equal(a.words.paid, '{대상자}님 {월} 고생 많으셨습니다'); assert.equal(a.words.none, '');
  assert.deepEqual(call({ op: 'months' }).months, [{ tab: '26/12월 분배', people: 7, sum: 10940020.5, noName: 1 }, { tab: '26/9월 분배', people: 1, sum: 100, noName: 0 }]);
});
ok('기본 문구는 관리 시트에서', () => {
  const s = mt('메시지'), r = s.d.findIndex(x => x && x[1] === '분배금 지급'); s.set(r, 2, '{대상자}님 감사합니다'); assert.equal(call({ op: 'check' }).words.paid, '{대상자}님 감사합니다');
  s.d.splice(r, 1); assert.equal(call({ op: 'check' }).words.paid, '{대상자}님 {월} 고생 많으셨습니다');
});
ok('기기키가 다르면 거절, 만료·비허용', () => {
  const u = mt('사용자'), r = userRow(me.code);
  assert.equal(call({ op: 'check', key: 'b'.repeat(64) }).state, '기기키 다름');
  u.set(r, 5, new FakeDate('2026-12-22T00:00:00+09:00')); assert.equal(call({ op: 'check' }).state, '만료');
  u.set(r, 5, new FakeDate('2026-12-23T00:00:00+09:00')); assert.equal(call({ op: 'check' }).state, '허용');
  u.set(r, 4, '비허용'); assert.equal(call({ op: 'check' }).state, '비허용'); u.set(r, 4, '허용');
  u.set(r, 6, true); ctx.onSheetEdit({ range: u.getRange(r, 6), value: 'TRUE' }); assert.equal(+u.get(r, 5) - +new FakeDate('2026-12-23T00:00:00+09:00'), 30 * 864e5); assert.equal(u.get(r, 6), false);
});
ok('혈맹원 이름 추리기', () => {
  call({ op: 'months' }); assert.equal(ctx.guess_('요정/혈맹사랑/82/별명'), '혈맹사랑'); assert.equal(ctx.guess_('라온제나'), ''); assert.equal(ctx.guess_('혈맹아라 요정 75'), '혈맹아라');
  assert.equal(tab('혈맹원').d.filter(r => r && r[1] === '요정/혈맹가람/77').length, 1);
});
ok('대상·이미 받음·대상 아님·애매함', () => {
  assert.equal(find('혈맹가람').n, 1050000); assert.equal(find('혈맹가람').month, '12월'); assert.equal(find('혈맹 나루').type, 'already');
  assert.equal(find('나그네').type, 'none'); assert.equal(find('혈맹가랑').type, 'unsure'); assert.equal(find('').type, 'unsure');
  assert.equal(find('혈맹쌍둥').type, 'unsure'); assert.equal(find('혈맹마루').type, 'unsure'); assert.equal(find('혈맹바다').type, 'unsure');
  assert.equal(find('라온제나').type, 'none');
  const r = tab('혈맹원').d.findIndex(x => x && x[1] === '라온제나'); tab('혈맹원').set(r, 2, '라온제나');
  assert.equal(find('라온제나').n, 200000);
  assert.equal(find('혈맹가람', { maxOnce: undefined }).type, 'unsure');
});
const res = (id, name, kind, amt, o) => call(Object.assign({ op: 'reserve', id, name, kind, n: amt, tab: kind === '분배금' ? '26/12월 분배' : '' }, base, o)).d;
const fin = (id, result, o) => call(Object.assign({ op: 'finish', id, result }, o));
ok('지급중이면 다시 주지 않음, 완료는 한 번만 반영', () => {
  assert.equal(res('tx-000001', '혈맹가람', '분배금', 1050000).type, 'pay');
  assert.equal(res('tx-000001', '혈맹가람', '분배금', 1050000).type, 'pay');   // 같은 요청 재전송
  assert.equal(res('tx-000002', '혈맹가람', '분배금', 1050000).type, 'unsure');
  assert.equal(dec.get(31, 10), false);
  fin('tx-000001', 'done'); fin('tx-000001', 'done'); fin('tx-000001', 'cancel');
  assert.equal(dec.get(31, 10), true); assert.equal(find('혈맹가람').type, 'already');
  dec.set(31, 10, false); assert.equal(find('혈맹가람').type, 'already'); dec.set(31, 10, true);
  assert.equal(mt('로그_2026').d.filter(r => r && r[8] === 'tx-000001:done').length, 1);
  assert.equal(mt('로그_2026').d.find(r => r && r[8] === 'tx-000001:done')[6], '12월 1,050,000');
});
ok('금액이 바뀌었거나 하루 한도를 넘으면 안 줌', () => {
  assert.equal(res('tx-000003', '혈맹다솜', '분배금', 299999).type, 'unsure');
  assert.equal(find('혈맹다솜').type, 'pay'); assert.equal(find('혈맹다솜', { maxDay: 1300000 }).type, 'unsure');
});
ok('취소하면 다시 줄 수 있고, 먼저 온 취소 뒤의 예약은 무효', () => {
  res('tx-000004', '혈맹다솜', '분배금', 300000); fin('tx-000004', 'cancel'); assert.equal(find('혈맹다솜').type, 'pay');
  fin('tx-000005', 'cancel', { name: '혈맹다솜', kind: '분배금' }); assert.equal(res('tx-000005', '혈맹다솜', '분배금', 300000).type, 'unsure');
  assert.equal(find('혈맹다솜').type, 'pay');
});
ok('확인필요는 막고, 관리자가 지급완료로 바꾸면 체크', () => {
  res('tx-000006', '혈맹다솜', '분배금', 300000); fin('tx-000006', 'check'); assert.equal(find('혈맹다솜').type, 'unsure');
  const s = tab('지급기록'), r = s.d.findIndex(x => x && x[10] === 'tx-000006'); s.set(r, 7, '지급완료');
  ctx.onSheetEdit({ range: s.getRange(r, 7), value: '지급완료', oldValue: '확인필요' });
  assert.equal(dec.get(33, 10), true);
});
ok('분배금 먼저, 카오개는 남은 만큼만', () => {
  const s = tab('카오개'), r = s.d.findIndex(x => x && x[1] === '혈맹가람'); s.set(r, 2, 3);
  assert.deepEqual([find('혈맹가람').kind, find('혈맹가람').n], ['카오개', 2]);
  res('tx-000007', '혈맹가람', '카오개', 2); assert.equal(find('혈맹가람').type, 'unsure'); fin('tx-000007', 'done');
  assert.equal(s.get(r, 3), 2); assert.equal(s.get(r, 4), 1); assert.equal(find('혈맹가람').n, 1);
  res('tx-000008', '혈맹가람', '카오개', 1); fin('tx-000008', 'done'); assert.equal(find('혈맹가람').type, 'already');
  s.set(r, 2, 4); assert.equal(find('혈맹가람').n, 1); assert.equal(find('혈맹가람', { kaoga: false }).type, 'already');
});
ok('로그: 후원 탭, 중복 없음, 해마다 새 탭, 계산식 막기', () => {
  const it = { id: 'g1', at: +clock, name: '', func: '후원', result: '저장', text: '=1+1 아데나' };
  call({ op: 'log', items: [it, it] }); call({ op: 'log', items: [it] });
  assert.equal(tab('후원').getLastRow(), 2); assert.equal(tab('후원').get(2, 2), '=1+1 아데나');
  call({ op: 'log', items: [{ id: 'n1', at: +new Date('2027-01-01T00:00:01+09:00'), func: '알림', result: '보냄', text: '@안녕' }] });
  assert.equal(mt('로그_2027').getLastRow(), 2); assert(mt('로그_2026'));
});
ok('여러 달을 고르면 오래된 달부터 한 달씩', () => {
  month('26/10월 분배', [['혈맹하늘', 700]]); month('26/11월 분배', [['기사/혈맹하늘/80', 800]]); 
  const ms = { months: ['26/11월 분배', '26/10월 분배'] };
  assert.deepEqual([find('혈맹하늘', ms).month, find('혈맹하늘', ms).n], ['10월', 700]);
  res('tx-000010', '혈맹하늘', '분배금', 700, { ...ms, tab: '26/10월 분배' }); assert.equal(find('혈맹하늘', ms).type, 'unsure'); fin('tx-000010', 'done');
  assert.deepEqual([find('혈맹하늘', ms).month, find('혈맹하늘', ms).n], ['11월', 800]);
  assert.equal(find('혈맹하늘', { months: ['26/10월 분배'] }).type, 'already');
  assert.equal(find('혈맹하늘', { months: ['26/8월 분배'] }).type, 'unsure'); assert.equal(find('혈맹하늘', { months: [] }).type, 'unsure');
  assert.equal(call({ op: 'months' }).months.find(m => m.tab === '26/10월 분배').people, 0);
});
const sub = { code: 'CLAN-WXYZ-2345', key: 'd'.repeat(64) };
ok('군주와 부군주가 같이 켜도 한 번만', () => {
  const d = month('27/1월 분배', [['요정/혈맹두리/70', 5000], ['혈맹세나', 6000]]); const o = { months: ['27/1월 분배'], tab: '27/1월 분배', maxDay: 9e9 };
  call({ op: 'check', ...sub }); allow(sub.code, '혈맹', '부군주'); assert.equal(call({ op: 'check', ...sub }).role, '부군주');
  // 둘 다 '줄 것 있음'을 본 뒤 거의 같이 예약
  assert.equal(find('혈맹두리', o).type, 'pay'); assert.equal(find('혈맹두리', { ...o, ...sub }).type, 'pay');
  assert.equal(res('tx-a00001', '혈맹두리', '분배금', 5000, o).type, 'pay'); assert.equal(res('tx-b00001', '혈맹두리', '분배금', 5000, { ...o, ...sub }).type, 'unsure');
  fin('tx-b00001', 'cancel', sub);                                   // 진 쪽의 취소가 이긴 쪽을 풀지 않음
  assert.equal(find('혈맹두리', { ...o, ...sub }).type, 'unsure');
  fin('tx-a00001', 'done'); assert.equal(find('혈맹두리', { ...o, ...sub }).type, 'already'); assert.equal(res('tx-b00002', '혈맹두리', '분배금', 5000, { ...o, ...sub }).type, 'already');
  assert.equal(d.get(31, 10), true);
  const rows = tab('지급기록').d.filter(r => r && r[4] === '혈맹두리'); assert.equal(rows.filter(r => r[7] === '지급완료').length, 1); assert.equal(rows.find(r => r[7] === '지급완료')[9], '군주');
  // 한쪽이 시트에 적는 바로 그 순간에 다른 쪽 요청이 들어오면 기다리다 거절
  let mid; const real = Sheet.prototype.set;
  Sheet.prototype.set = function (r, c, v) { if (v === '지급중' && !mid) { mid = 1; mid = call({ op: 'reserve', id: 'tx-b00003', name: '혈맹세나', kind: '분배금', n: 6000, ...base, ...o, ...sub }); } return real.call(this, r, c, v); };
  try { assert.equal(res('tx-a00003', '혈맹세나', '분배금', 6000, o).type, 'pay'); } finally { Sheet.prototype.set = real; }
  assert.equal(mid.msg, 'busy'); assert.equal(res('tx-b00003', '혈맹세나', '분배금', 6000, { ...o, ...sub }).type, 'unsure');
});
ok('다른 혈맹은 자기 시트만', () => {
  const b = new Book(SHEET_B), other = { code: 'CLAN-OTHE-R234', key: 'e'.repeat(64) }, c = mt('혈맹'), o = { months: ['26/12월 분배'], ...other };
  month('26/12월 분배', [['요정/바람가람/77', 777]], b); call({ op: 'check', ...other });
  const edit = (r, col, v) => { c.set(r, col, v); ctx.onSheetEdit({ range: c.getRange(r, col), value: v }); };
  edit(3, 1, '바람'); assert.equal(c.get(3, 3), '분배 시트 링크를 넣어 주세요');
  edit(3, 2, 'https://docs.google.com/spreadsheets/d/' + 'Z'.repeat(44) + '/edit'); assert(c.get(3, 3).startsWith('열 수 없어요'));
  allow(other.code, '바람', '군주'); assert.equal(call({ op: 'months', ...other }).ok, false);
  b.locked = true; edit(3, 2, 'https://docs.google.com/spreadsheets/d/' + SHEET_B + '/edit#gid=0'); assert(c.get(3, 3).startsWith('열 수 없어요')); b.locked = false;
  edit(3, 2, 'https://docs.google.com/spreadsheets/d/' + SHEET_B + '/edit#gid=0'); assert.equal(c.get(3, 3), '연결됨 · 달 1개'); assert.equal(triggers.length, 3);
  assert.equal(call({ op: 'months', ...other }).months[0].sum, 777); assert.equal(find('바람가람', o).n, 777); assert.equal(find('혈맹다솜', o).type, 'none'); assert.equal(find('바람가람').type, 'none');
  res('tx-c00001', '바람가람', '분배금', 777, o); fin('tx-c00001', 'cancel'); assert.equal(find('바람가람', o).type, 'unsure');   // 다른 혈맹 기기가 풀지 못함
  fin('tx-c00001', 'done', other); assert.equal(b.getSheetByName('26/12월 분배').get(31, 10), true);
  assert.equal(mt('로그_2026').d.find(r => r && r[8] === 'tx-c00001:done')[2], '바람');
  edit(4, 1, '바람'); assert.equal(c.get(4, 3), '같은 이름의 혈맹이 있어요'); assert.equal(call({ op: 'check', ...other }).state, '혈맹 없음');
});
ok('혈맹 시트에는 기기코드와 기기키가 없음', () => {
  assert.equal(tab('지급기록').hidden, 10); assert.equal(tab('후원').hidden, 3);
  for (const b of [book, books[SHEET_B]]) { const all = JSON.stringify(b.sheets.map(s => s.d)); assert(!/CLAN-[A-Z0-9]{4}-/.test(all) && !/([a-e])\1{20}/.test(all)); }
  assert(mt('로그_2026').d.some(r => r && String(r[7]) === '군주 ' + me.code));
});
ok('앱에서 고친 문구는 혈맹끼리 같이 쓰고 기본으로 되돌림', () => {
  const text = '{대상자}님 수고하셨어요';
  let a = call({ op: 'word', k: 'paid', text }); assert(a.ok); assert.deepEqual([a.words.paid, a.own], [text, ['paid']]);
  assert.equal(call({ op: 'check', ...sub }).words.paid, text);                       // 부군주에게도
  call({ op: 'word', k: 'paid', text: text + '!', ...sub }); assert.equal(call({ op: 'check' }).words.paid, text + '!'); assert.equal(mt('혈맹 메시지').getLastRow(), 2);
  assert.equal(mt('혈맹 메시지').get(2, 5), '부군주 ' + sub.code);
  mt('혈맹').set(4, 1, ''); const other = { code: 'CLAN-OTHE-R234', key: 'e'.repeat(64) };
  a = call({ op: 'check', ...other }); assert(a.ok); assert.deepEqual([a.words.paid, a.own], ['{대상자}님 {월} 고생 많으셨습니다', []]);   // 다른 혈맹은 그대로
  a = call({ op: 'word', k: 'paid' }); assert.deepEqual([a.words.paid, a.own], ['{대상자}님 {월} 고생 많으셨습니다', []]); assert.equal(mt('혈맹 메시지').getLastRow(), 1);
  assert.equal(call({ op: 'word', k: 'none', text: '=1+1' }).words.none, '=1+1'); assert.deepEqual(call({ op: 'word', k: 'none', text: '' }).own, ['none']); call({ op: 'word', k: 'none' });
  assert.equal(call({ op: 'word', k: 'give', text: ' , ' }).ok, false); assert.equal(call({ op: 'word', k: 'paid', text: '가'.repeat(101) }).ok, false); assert.equal(call({ op: 'word', k: '__proto__', text: 'x' }).ok, false);
});
console.log(n + '개 통과');
