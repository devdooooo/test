// 시트를 흉내 내서 서버 규칙을 시험: node server/test.js
const fs = require('fs'), vm = require('vm'), assert = require('assert'), path = require('path');
const sheets = [];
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
  constructor(n) { this.n = n; this.d = []; }
  getName() { return this.n; }
  get(r, c) { const v = (this.d[r] || [])[c]; if (typeof v === 'string' && v.startsWith('=IF(B')) return Math.max(0, this.get(r, 2) - this.get(r, 3)); return v === undefined ? '' : v; }
  set(r, c, v) { if (typeof v === 'string' && v[0] === "'") v = v.slice(1); (this.d[r] = this.d[r] || [])[c] = v; }
  getLastRow() { for (let r = this.d.length - 1; r > 0; r--) if ((this.d[r] || []).some(v => v !== '' && v !== undefined)) return r; return 0; }
  getRange(r, c, h = 1, w = 1) { if (typeof r === 'string') return new Range(this, 1, 1, 1, 1); assert(h > 0 && w > 0, 'range'); return new Range(this, r, c, h, w); }
  setFrozenRows() {} setColumnWidth() {}
}
const book = { getSheetByName: n => sheets.find(s => s.n === n) || null, insertSheet: n => { const s = new Sheet(n); sheets.push(s); return s; }, getSheets: () => sheets, getSpreadsheetTimeZone: () => 'Asia/Seoul' };
let clock = new Date('2026-12-23T12:00:00+09:00');
class FakeDate extends Date { constructor(...a) { a.length ? super(...a) : super(clock); } static now() { return +clock; } }
const dv = { requireValueInList() { return dv; }, build() { return {}; } };
const ctx = vm.createContext({
  Date: FakeDate, console, SpreadsheetApp: { openById: () => book, flush() {}, newDataValidation: () => dv },
  ScriptApp: { getProjectTriggers: () => [{ getHandlerFunction: () => 'onSheetEdit' }] },
  LockService: { getScriptLock: () => ({ tryLock: () => true, releaseLock() {} }) },
  ContentService: { MimeType: {}, createTextOutput: t => ({ setMimeType: () => t }) },
  Utilities: { formatDate(d, z, f) { const s = new Date(+d + 9 * 3600e3).toISOString(); const y = s.slice(0, 4), md = s.slice(5, 7) + s.slice(8, 10); return f === 'yyyy' ? y : y + md; } }
});
vm.runInContext(fs.readFileSync(path.join(__dirname, 'clan-server.gs'), 'utf8'), ctx);

function month(name, rows) {
  const s = new Sheet(name); sheets.push(s);
  rows.forEach(([nick, sum, paid], i) => { s.set(31 + i, 2, nick); s.set(31 + i, 9, sum); s.set(31 + i, 10, !!paid); });
  for (let r = 31 + rows.length; r <= 230; r++) s.set(r, 10, false);
  return s;
}
month('분배 양식', []); month('26/9월 분배', [['혈맹옛날', 100]]);
const dec = month('26/12월 분배', [['요정/혈맹가람/77', 1050000], ['혈맹나루', 500000, true], ['요정 혈맹다솜 70', 300000], ['라온제나', 200000], ['법사/혈맹마루/도적/쉾/78', 9000000], ['기사/혈맹쌍둥/1', 10], ['법사/혈맹쌍둥/2', 10], ['요정/혈맹바다(라이프)', 390000.5]]);
ctx.setup(); ctx.setup();

const K = 'a'.repeat(64), me = { code: 'CLAN-ABCD-EFGH', key: K, v: '0.1.0' };
const call = o => JSON.parse(ctx.doPost({ postData: { contents: JSON.stringify(Object.assign({}, me, o)) } }));
const base = { months: ['26/12월 분배'], pay: true, kaoga: true, per: 2, maxOnce: 3000000, maxDay: 1500000 };
const find = (name, o) => call(Object.assign({ op: 'find', name }, base, o)).d;
const tab = n => book.getSheetByName(n);
let n = 0; const ok = (name, f) => { f(); n++; console.log('  ok', name); };

ok('등록 전에는 대기, 지급 요청 거절', () => {
  assert.equal(call({ op: 'check' }).state, '대기');
  assert.equal(call({ op: 'find', name: '혈맹가람' }).ok, false);
  tab('사용자').set(2, 2, '허용');
  const a = call({ op: 'check' }); assert(a.ok); assert.deepEqual(a.months, [{ tab: '26/12월 분배', people: 7, sum: 10940020.5, noName: 1 }, { tab: '26/9월 분배', people: 1, sum: 100, noName: 0 }]); assert.equal(a.admin, false);
  assert.equal(find('혈맹가람').type, 'none');   // 관리자 기기가 아니면 분배금 없음
  tab('사용자').set(2, 9, true);
});
ok('기기키가 다르면 거절, 만료·차단', () => {
  assert.equal(call({ op: 'check', key: 'b'.repeat(64) }).state, '기기키 다름');
  tab('사용자').set(2, 3, new FakeDate('2026-12-22T00:00:00+09:00')); assert.equal(call({ op: 'check' }).state, '만료');
  tab('사용자').set(2, 3, new FakeDate('2026-12-23T00:00:00+09:00')); assert.equal(call({ op: 'check' }).state, '허용');
  tab('사용자').set(2, 2, '차단'); assert.equal(call({ op: 'check' }).state, '차단'); tab('사용자').set(2, 2, '허용');
});
ok('혈맹원 이름 추리기', () => {
  assert.equal(ctx.guess_('요정/혈맹사랑/82/별명'), '혈맹사랑'); assert.equal(ctx.guess_('라온제나'), ''); assert.equal(ctx.guess_('혈맹아라 요정 75'), '혈맹아라');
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
  assert.equal(tab('로그_2026').d.filter(r => r && r[6] === 'tx-000001:done').length, 1);
  assert.equal(tab('로그_2026').d.find(r => r && r[6] === 'tx-000001:done')[5], '12월 1,050,000');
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
  assert.equal(tab('로그_2027').getLastRow(), 2); assert(tab('로그_2026'));
});
ok('여러 달을 고르면 오래된 달부터 한 달씩', () => {
  month('26/10월 분배', [['혈맹하늘', 700]]); month('26/11월 분배', [['기사/혈맹하늘/80', 800]]); 
  const ms = { months: ['26/11월 분배', '26/10월 분배'] };
  assert.deepEqual([find('혈맹하늘', ms).month, find('혈맹하늘', ms).n], ['10월', 700]);
  res('tx-000010', '혈맹하늘', '분배금', 700, { ...ms, tab: '26/10월 분배' }); assert.equal(find('혈맹하늘', ms).type, 'unsure'); fin('tx-000010', 'done');
  assert.deepEqual([find('혈맹하늘', ms).month, find('혈맹하늘', ms).n], ['11월', 800]);
  assert.equal(find('혈맹하늘', { months: ['26/10월 분배'] }).type, 'already');
  assert.equal(find('혈맹하늘', { months: ['26/8월 분배'] }).type, 'unsure'); assert.equal(find('혈맹하늘', { months: [] }).type, 'unsure');
  assert.equal(call({ op: 'check' }).months.find(m => m.tab === '26/10월 분배').people, 0);
});
console.log(n + '개 통과');
