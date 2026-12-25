/** ① 관리자 키 — 지금 쓰고 있는 키로 바꾸세요 (한 번 setup 을 실행하면 저장돼서, 다음부터는 안 바꿔도 돼요) */
const ADMIN_KEY = 'CHANGE-ME-로그관리키';

/**
 * 두두 로그 관리 서버 (구글 시트 + 드라이브 + Apps Script) — ATS 매니저·턴사냥 공용
 *
 * 하는 일
 *  - [최근 기록 보내기]의 글자 로그를 드라이브 '두두 로그' 폴더에 .txt로 보관 (7일)
 *  - 관리자 기기의 [실시간 로그 전송]: 실패 직전 1분 기록 + 화면 이미지. 이미지는 2일 뒤 휴지통 없이 완전히 삭제
 *  - 시트 '로그' 탭에 한 줄씩 목록
 *  - 이미지는 인증 시트 '사용자' 탭의 '관리자' 칸이 체크된 기기 것만, 앱마다 하루 100장까지, 폴더가 1GB보다 작을 때만 받음
 *  - Claude가 분석할 수 있게 관리자 키로 목록/내용을 읽는 주소 제공 (doGet)
 *
 * 이미 쓰고 있는 서버 고치기
 *  1. 지금 코드의 ADMIN_KEY 값을 복사해 두기
 *  2. 코드 전체를 이 코드로 바꾸고, 맨 위 ADMIN_KEY 에 그 값을 넣고 저장 (💾)
 *  3. 왼쪽 '서비스' 옆 [+] → Drive API → [추가]
 *  4. 위쪽 함수 목록에서 setup 을 고르고 [실행] → 권한 허용 → 실행 로그에 '준비 끝'이 나오는지 확인
 *  5. [배포] → [배포 관리] → 연필(수정) → 버전 '새 버전' → [배포]  (주소 그대로)
 *
 * 처음 설치: https://script.google.com/home/projects/create 에서 2~4번을 한 다음
 *  [배포] → [새 배포] → 유형 '웹 앱' → 실행: 나 / 액세스 권한: 모든 사용자 → [배포] → 나오는 URL을 Claude에게 보내기
 *
 * Claude 분석용 주소 (관리자 키 필요)
 *  - 목록:  …/exec?key=관리자키&op=list&days=7   (&type=elfats ATS매니저만 · &type=turnhunt 턴ATS만)
 *  - 내용:  …/exec?key=관리자키&op=get&id=파일ID
 *  - 최근 N개 한꺼번에: …/exec?key=관리자키&op=recent&n=5
 *  - 분석 메모 남기기: …/exec?key=관리자키&op=note&id=파일ID&text=메모
 */
/** 연결할 구글 시트 (인증 시트와 같은 시트 — '로그' 탭을 따로 씀) */
const SHEET_ID = '1sBkwpwVMyM72dyYxxagRAdwE94zftEgQqnsOhmGZdX0';
const KEEP_DAYS = 7;                     // 글자 보관
const IMG_KEEP_DAYS = 2;                 // 이미지 보관
const MAX_CHARS = 400000;                // 한 번에 받는 최대 글자 수
const MAX_IMAGES = 3;                    // 한 번에 받는 최대 이미지 수
const MAX_IMAGE_BYTES = 1500000;         // 이미지 한 장 최대 크기
const IMAGES_PER_DAY = 100;              // 앱마다 하루에 받는 이미지 수
const FOLDER_LIMIT = 1024 * 1024 * 1024; // 폴더가 1GB를 넘으면 글자만 받음
const FOLDER = '두두 로그';
const SHEET = '로그';
const HEAD = ['받은시간', '로그 종류', '버전', '기기코드', '메모', '줄수', '파일ID', '파일', 'Claude 분석', '이미지'];
/** 앱이 보낸 app 값 → 로그 종류 (시트·파일 이름·목록에 그대로 보임) */
const TYPES = { elfats: 'ATS매니저', turnhunt: '턴ATS' };
/** 이 서버가 만든 이미지 이름 — 이 모양의 파일만 완전히 삭제함 */
const OUR_IMAGE = /^\d{8}_\d{6}_.+_DUDU-[A-Z0-9]{4}-[A-Z0-9]{4}_실시간_\d\.(jpg|png)$/;
/** 이름을 바꾸기 전에 받은 줄(요정ATS)도 같은 종류로 봄 */
function same_(saved, want) { return !want || (saved === '요정ATS' ? TYPES.elfats : saved) === want; }
function type_(app) { return TYPES[app] || app || '알 수 없음'; }
function props_() { return PropertiesService.getScriptProperties(); }

/** 코드에 적은 키, 안 바꿨으면 전에 setup 으로 저장한 키 */
function adminKey_() {
  return ADMIN_KEY.indexOf('CHANGE-ME') === 0 ? (props_().getProperty('ADMIN_KEY') || '') : ADMIN_KEY;
}

function setup() {
  sheet_();
  const dir = folder_();
  if (!ScriptApp.getProjectTriggers().some(t => t.getHandlerFunction() === 'cleanup')) {
    ScriptApp.newTrigger('cleanup').timeBased().everyDays(1).atHour(4).create();
  }
  const key = adminKey_();
  if (key) props_().setProperty('ADMIN_KEY', key);
  // 완전 삭제가 되는지 빈 파일로 시험
  let drive = false;
  const f = dir.createFile('시험_지워도_됨.txt', '시험', MimeType.PLAIN_TEXT);
  try { Drive.Files.remove(f.getId()); drive = true; } catch (x) { f.setTrashed(true); }
  countBytes_();
  console.log((drive && key ? '준비 끝' : '아직이에요') +
    ' · 관리자 키 ' + (key ? '있음' : '없음 → 맨 위 ADMIN_KEY 에 넣고 다시 실행') +
    ' · 이미지 완전 삭제 ' + (drive ? '됨' : "안 됨 → 왼쪽 '서비스'에서 Drive API 를 추가하고 다시 실행"));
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
  } else if (!sh.getRange(1, HEAD.length).getValue()) {
    // 예전 시트에는 '이미지' 칸이 없음
    sh.getRange(1, HEAD.length).setValue(HEAD[HEAD.length - 1]).setFontWeight('bold').setBackground('#e8eefc');
  }
  return sh;
}

function folder_() {
  const it = DriveApp.getFoldersByName(FOLDER);
  return it.hasNext() ? it.next() : DriveApp.createFolder(FOLDER);
}

/** 인증 시트에서 '관리자' 칸이 체크된 기기인지 (차단된 기기는 아님) */
function isAdmin_(code) {
  const sh = SpreadsheetApp.openById(SHEET_ID).getSheetByName('사용자');
  if (!sh || sh.getLastRow() < 2) return false;
  const v = sh.getDataRange().getValues();
  const col = v[0].findIndex(h => String(h).trim() === '관리자');
  if (col < 0) return false;
  const row = v.find((r, i) => i > 0 && String(r[0]).toUpperCase().trim() === code);
  return !!row && row[col] === true && String(row[1]) !== '차단';
}

/** 폴더 크기를 다시 잼 (받을 때마다 재면 느려서 하루 한 번 재고, 그 사이에는 받은 만큼 더함) */
function countBytes_() {
  let n = 0;
  const it = folder_().getFiles();
  while (it.hasNext()) n += it.next().getSize();
  props_().setProperty('BYTES', String(n));
}

/** 받을 수 있는 이미지 수만큼 자리를 잡음 (앱마다 하루 IMAGES_PER_DAY 장). 결과 = 받을 수 */
function takeImages_(app, want) {
  const day = Utilities.formatDate(new Date(), Session.getScriptTimeZone(), 'yyyyMMdd');
  const p = props_(), k = 'IMG_' + app, cur = (p.getProperty(k) || '').split(':');
  const used = cur[0] === day ? Number(cur[1]) || 0 : 0;
  const n = Math.max(0, Math.min(want, IMAGES_PER_DAY - used));
  if (n > 0) p.setProperty(k, day + ':' + (used + n));
  return n;
}

/** base64 → 이미지 (jpg·png 만, 아니면 null) */
function image_(b64) {
  try {
    if (typeof b64 !== 'string' || b64.length > MAX_IMAGE_BYTES * 1.4) return null;
    const b = Utilities.base64Decode(b64);
    if ((b[0] & 255) === 0xff && (b[1] & 255) === 0xd8) return { bytes: b, type: 'image/jpeg', ext: 'jpg' };
    if ((b[0] & 255) === 0x89 && b[1] === 0x50) return { bytes: b, type: 'image/png', ext: 'png' };
  } catch (x) {}
  return null;
}

/**
 * 앱 → 서버 (JSON)
 *  - app, v, code, note, log : 글자 로그 (예전 앱도 이대로 보냄)
 *  - live: true, images: [base64, …] : 실시간 로그 전송
 * 응답: {ok, id, type, images: 저장한 이미지 수, why: 이미지를 덜 받은 이유}
 */
function doPost(e) {
  let o = {};
  try { o = JSON.parse(e.postData.contents || '{}'); } catch (x) { return out_({ ok: false, msg: 'bad json' }); }
  const code = String(o.code || '').toUpperCase().trim();
  if (!/^DUDU-[A-Z0-9]{4}-[A-Z0-9]{4}$/.test(code)) return out_({ ok: false, msg: 'bad code' });
  const app = String(o.app || '').slice(0, 20);
  const type = type_(app).replace(/[\\/:*?"<>|]/g, '');
  const log = String(o.log || '').slice(-MAX_CHARS);
  if (!log.trim()) return out_({ ok: false, msg: 'empty' });
  const live = o.live === true;

  let imgs = live && Array.isArray(o.images) ? o.images.slice(0, MAX_IMAGES).map(image_).filter(Boolean) : [];
  let why = '';
  if (imgs.length && !TYPES[app]) { imgs = []; why = 'app'; }
  if (imgs.length && !isAdmin_(code)) { imgs = []; why = 'admin'; }

  const lock = LockService.getScriptLock();
  lock.waitLock(20000);
  try {
    const now = new Date(), dir = folder_();
    const base = Utilities.formatDate(now, Session.getScriptTimeZone(), 'yyyyMMdd_HHmmss') + '_' + type + '_' + code + (live ? '_실시간' : '');
    const f = dir.createFile(base + '.txt', log, MimeType.PLAIN_TEXT);
    let bytes = Number(props_().getProperty('BYTES')) || 0;
    if (imgs.length && bytes > FOLDER_LIMIT) { imgs = []; why = 'full'; }
    if (imgs.length) {
      const n = takeImages_(app, imgs.length);
      if (n < imgs.length) { imgs = imgs.slice(0, n); why = 'day'; }
    }
    // 이미지가 실패해도 글자 로그는 남김
    const urls = [];
    imgs.forEach((m, i) => {
      try {
        urls.push(dir.createFile(Utilities.newBlob(m.bytes, m.type, base + '_' + (i + 1) + '.' + m.ext)).getUrl());
        bytes += m.bytes.length;
      } catch (x) { why = 'save'; }
    });
    props_().setProperty('BYTES', String(bytes + log.length * 2));
    sheet_().appendRow([now, type, String(o.v || ''), code, (live ? '[실시간] ' : '') + String(o.note || '').slice(0, 500),
      log.split('\n').length, f.getId(), f.getUrl(), '', urls.join('\n')]);
    return out_({ ok: true, id: f.getId(), type: type, images: urls.length, why: why });
  } finally {
    lock.releaseLock();
  }
}

/** 관리자(Claude) → 서버: 목록·내용 읽기 */
function doGet(e) {
  const p = (e && e.parameter) || {};
  const key = adminKey_();
  if (!key || p.key !== key) return text_('관리자 키가 맞지 않아요');
  const sh = sheet_();
  const rows = sh.getLastRow() > 1 ? sh.getRange(2, 1, sh.getLastRow() - 1, HEAD.length).getValues() : [];
  const tz = Session.getScriptTimeZone();
  const fmt = d => Utilities.formatDate(new Date(d), tz, 'MM-dd HH:mm');
  if (p.op === 'list') {
    const days = Number(p.days) || KEEP_DAYS, from = Date.now() - days * 86400000;
    const want = p.type ? type_(p.type) : '';   // &type=elfats 또는 turnhunt 로 한 종류만
    const list = rows.filter(r => new Date(r[0]).getTime() >= from && same_(r[1], want)).reverse()
      .map(r => [fmt(r[0]), r[1], 'v' + r[2], r[3], r[5] + '줄', 'id=' + r[6], r[4] ? '메모: ' + r[4] : '', r[9] ? '이미지: ' + String(r[9]).split('\n').join(' ') : '', r[8] ? '분석: ' + r[8] : ''].filter(Boolean).join(' · '));
    return text_(list.length ? list.join('\n') : '받은 로그가 없어요');
  }
  if (p.op === 'get' && p.id) {
    try { return text_(DriveApp.getFileById(p.id).getBlob().getDataAsString()); } catch (x) { return text_('없는 파일이에요 (7일이 지나 지워졌을 수 있어요)'); }
  }
  if (p.op === 'recent') {
    const n = Math.min(Number(p.n) || 3, 10);
    const want = p.type ? type_(p.type) : '';
    const pick = rows.filter(r => same_(r[1], want)).slice(-n).reverse();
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

/**
 * 매일 새벽 정리
 *  - 실시간 이미지: 2일이 지나면 휴지통을 거치지 않고 완전히 삭제 (Drive 서비스가 없으면 휴지통으로)
 *  - 글자 로그와 시트 줄: 7일이 지나면 삭제
 */
function cleanup() {
  const now = Date.now(), limit = now - KEEP_DAYS * 86400000, imgLimit = now - IMG_KEEP_DAYS * 86400000;
  const it = folder_().getFiles();
  while (it.hasNext()) {
    const f = it.next(), t = f.getDateCreated().getTime();
    if (OUR_IMAGE.test(f.getName())) {
      if (t < imgLimit) { try { Drive.Files.remove(f.getId()); } catch (x) { f.setTrashed(true); } }
    } else if (t < limit) f.setTrashed(true);
  }
  countBytes_();
  const sh = sheet_();
  const n = sh.getLastRow() - 1;
  if (n < 1) return;
  const vals = sh.getRange(2, 1, n, HEAD.length).getValues();
  for (let i = n - 1; i >= 0; i--) {
    const t = new Date(vals[i][0]).getTime();
    if (t < limit) sh.deleteRow(i + 2);
    else if (t < imgLimit && vals[i][HEAD.length - 1]) sh.getRange(i + 2, HEAD.length).setValue('');   // 지워진 이미지 주소
  }
}

function out_(o) { return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON); }
function text_(s) { return ContentService.createTextOutput(s).setMimeType(ContentService.MimeType.TEXT); }
