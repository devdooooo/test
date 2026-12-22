/**
 * 두두 로그 관리 서버 (구글 시트 + 드라이브 + Apps Script) — 요정사냥·턴사냥 공용
 *
 * 하는 일
 *  - 앱의 [최근 기록 보내기]가 보낸 글자 로그(활동 기록 + 디버그 로그)를 받아 드라이브 '두두 로그' 폴더에 .txt로 보관
 *  - 시트 '로그' 탭에 한 줄씩 목록 (시간·로그 종류(요정ATS/턴ATS)·버전·기기코드·메모·줄수·파일)
 *  - 이미지·영상은 받지 않음 (글자만). 로그는 최대 7일 보관 → 매일 새벽 자동 삭제
 *  - Claude가 분석할 수 있게 관리자 키로 목록/내용을 읽는 주소 제공 (doGet)
 *
 * 코드를 고친 뒤 다시 배포: [배포] → [배포 관리] → 연필(수정) → 버전 '새 버전' → [배포]  (주소 그대로)
 *  ※ 이미 '로그' 탭이 있으면 B1 칸 제목만 '로그 종류'로 바꿔 주세요
 *
 * 설치 (휴대폰도 가능 — 크롬에서 '데스크톱 사이트'로)
 *  1. https://script.google.com/home/projects/create 열기 (새 프로젝트 — 인증 서버와 따로)
 *  2. 원래 코드를 지우고 이 코드 전체를 붙여넣기
 *  3. 아래 ADMIN_KEY 를 아무도 모르는 긴 글자로 바꾸고 저장 (💾)
 *  4. 위쪽 함수 목록에서 setup 을 고르고 [실행] → 권한 허용 (시트·드라이브)
 *     → 시트에 '로그' 탭, 드라이브에 '두두 로그' 폴더, 매일 새벽 정리 트리거가 생김
 *  5. [배포] → [새 배포] → 유형 '웹 앱' → 실행: 나 / 액세스 권한: 모든 사용자 → [배포]
 *  6. 나오는 웹 앱 URL(https://script.google.com/macros/s/…/exec)과 ADMIN_KEY 를 Claude에게 보내기
 *
 * Claude 분석용 주소 (관리자 키 필요)
 *  - 목록:  …/exec?key=관리자키&op=list&days=7   (&type=elfats 요정ATS만 · &type=turnhunt 턴ATS만)
 *  - 내용:  …/exec?key=관리자키&op=get&id=파일ID
 *  - 최근 N개 한꺼번에: …/exec?key=관리자키&op=recent&n=5
 *  - 분석 메모 남기기: …/exec?key=관리자키&op=note&id=파일ID&text=메모
 */
/** 연결할 구글 시트 (인증 시트를 같이 써도 됨 — '로그' 탭이 새로 생김) */
const SHEET_ID = '1sBkwpwVMyM72dyYxxagRAdwE94zftEgQqnsOhmGZdX0';
/** Claude가 로그를 읽을 때 쓰는 관리자 키 — 꼭 바꾸세요 */
const ADMIN_KEY = 'CHANGE-ME-로그관리키';
const KEEP_DAYS = 7;
const MAX_CHARS = 400000;           // 한 번에 받는 최대 글자 수
const FOLDER = '두두 로그';
const SHEET = '로그';
const HEAD = ['받은시간', '로그 종류', '버전', '기기코드', '메모', '줄수', '파일ID', '파일', 'Claude 분석'];
/** 앱이 보낸 app 값 → 로그 종류 (시트·파일 이름·목록에 그대로 보임) */
const TYPES = { elfats: '요정ATS', turnhunt: '턴ATS' };
function type_(app) { return TYPES[app] || app || '알 수 없음'; }

function setup() {
  sheet_();
  folder_();
  if (!ScriptApp.getProjectTriggers().some(t => t.getHandlerFunction() === 'cleanup')) {
    ScriptApp.newTrigger('cleanup').timeBased().everyDays(1).atHour(4).create();
  }
}

function sheet_() {
  const ss = SpreadsheetApp.openById(SHEET_ID);
  let sh = ss.getSheetByName(SHEET);
  if (!sh) {
    sh = ss.insertSheet(SHEET);
    sh.appendRow(HEAD);
    sh.setFrozenRows(1);
    sh.getRange(1, 1, 1, HEAD.length).setFontWeight('bold').setBackground('#e8eefc');
    sh.getRange('A2:A').setNumberFormat('yyyy-mm-dd hh:mm:ss');
    sh.setColumnWidth(5, 220); sh.setColumnWidth(9, 320);
  }
  return sh;
}

function folder_() {
  const it = DriveApp.getFoldersByName(FOLDER);
  return it.hasNext() ? it.next() : DriveApp.createFolder(FOLDER);
}

/** 앱 → 서버: 글자 로그 받기 (JSON: app, v, code, note, log) */
function doPost(e) {
  let o = {};
  try { o = JSON.parse(e.postData.contents || '{}'); } catch (x) { return out_({ ok: false, msg: 'bad json' }); }
  const code = String(o.code || '').toUpperCase().trim();
  if (!/^DUDU-[A-Z0-9]{4}-[A-Z0-9]{4}$/.test(code)) return out_({ ok: false, msg: 'bad code' });
  const app = String(o.app || '').slice(0, 20);
  const type = type_(app);
  const log = String(o.log || '').slice(-MAX_CHARS);   // 글자만 (이미지·영상은 안 받음)
  if (!log.trim()) return out_({ ok: false, msg: 'empty' });
  const lock = LockService.getScriptLock();
  lock.waitLock(10000);
  try {
    const now = new Date();
    const name = Utilities.formatDate(now, Session.getScriptTimeZone(), 'yyyyMMdd_HHmmss') + '_' + type + '_' + code + '.txt';
    const f = folder_().createFile(name, log, MimeType.PLAIN_TEXT);
    sheet_().appendRow([now, type, String(o.v || ''), code, String(o.note || '').slice(0, 500),
      log.split('\n').length, f.getId(), f.getUrl(), '']);
    return out_({ ok: true, id: f.getId(), type: type });
  } finally {
    lock.releaseLock();
  }
}

/** 관리자(Claude) → 서버: 목록·내용 읽기 */
function doGet(e) {
  const p = (e && e.parameter) || {};
  if (p.key !== ADMIN_KEY || ADMIN_KEY.indexOf('CHANGE-ME') === 0) return text_('관리자 키가 맞지 않아요');
  const sh = sheet_();
  const rows = sh.getLastRow() > 1 ? sh.getRange(2, 1, sh.getLastRow() - 1, HEAD.length).getValues() : [];
  const tz = Session.getScriptTimeZone();
  const fmt = d => Utilities.formatDate(new Date(d), tz, 'MM-dd HH:mm');
  if (p.op === 'list') {
    const days = Number(p.days) || KEEP_DAYS, from = Date.now() - days * 86400000;
    const want = p.type ? type_(p.type) : '';   // &type=elfats 또는 turnhunt 로 한 종류만
    const list = rows.filter(r => new Date(r[0]).getTime() >= from && (!want || r[1] === want)).reverse()
      .map(r => [fmt(r[0]), r[1], 'v' + r[2], r[3], r[5] + '줄', 'id=' + r[6], r[4] ? '메모: ' + r[4] : '', r[8] ? '분석: ' + r[8] : ''].filter(Boolean).join(' · '));
    return text_(list.length ? list.join('\n') : '받은 로그가 없어요');
  }
  if (p.op === 'get' && p.id) {
    try { return text_(DriveApp.getFileById(p.id).getBlob().getDataAsString()); } catch (x) { return text_('없는 파일이에요 (7일이 지나 지워졌을 수 있어요)'); }
  }
  if (p.op === 'recent') {
    const n = Math.min(Number(p.n) || 3, 10);
    const want = p.type ? type_(p.type) : '';
    const pick = rows.filter(r => !want || r[1] === want).slice(-n).reverse();
    return text_(pick.map(r => {
      let body = '';
      try { body = DriveApp.getFileById(r[6]).getBlob().getDataAsString(); } catch (x) { body = '(파일 없음)'; }
      return '########## ' + fmt(r[0]) + ' · ' + r[1] + ' v' + r[2] + ' · ' + r[3] + (r[4] ? ' · 메모: ' + r[4] : '') + '\n' + body;
    }).join('\n\n'));
  }
  if (p.op === 'note' && p.id) {
    for (let i = 0; i < rows.length; i++) if (rows[i][6] === p.id) { sh.getRange(i + 2, 9).setValue(String(p.text || '').slice(0, 2000)); return text_('메모 저장'); }
    return text_('없는 파일이에요');
  }
  return text_('op=list | get&id= | recent&n= | note&id=&text=');
}

/** 매일 새벽: 7일 넘은 로그 파일과 시트 줄 삭제 (폴더 안 이미지·영상이 있으면 바로 삭제) */
function cleanup() {
  const limit = Date.now() - KEEP_DAYS * 86400000;
  const it = folder_().getFiles();
  while (it.hasNext()) {
    const f = it.next();
    const media = /^(image|video)\//.test(f.getMimeType());
    if (media || f.getDateCreated().getTime() < limit) f.setTrashed(true);
  }
  const sh = sheet_();
  const n = sh.getLastRow() - 1;
  if (n < 1) return;
  const vals = sh.getRange(2, 1, n, 1).getValues();
  for (let i = n - 1; i >= 0; i--) if (new Date(vals[i][0]).getTime() < limit) sh.deleteRow(i + 2);
}

function out_(o) { return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON); }
function text_(s) { return ContentService.createTextOutput(s).setMimeType(ContentService.MimeType.TEXT); }
