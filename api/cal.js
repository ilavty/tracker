// index 일정 -> 아이폰 캘린더 구독용 .ics (Vercel 함수). 주소: /cal.ics
// 읽는 곳은 widget_ios.js와 같은 Firebase 경로. 회독 날짜(트래커)와 날짜별 공부계획(플래너)을 하루짜리 일정으로 내보냄.
const DB = 'https://tracker-d3a39-default-rtdb.firebaseio.com/study_records/my_study_data_final10/';
const KST = 9 * 3600 * 1000;

const arr = x => Array.isArray(x) ? x.filter(v => v != null) : (x && typeof x === 'object' ? Object.values(x).filter(v => v != null) : []);
const parse = v => { if (v == null) return null; if (typeof v === 'string') { try { return JSON.parse(v); } catch (e) { return null; } } return v; };
const strip = s => String(s == null ? '' : s).replace(/<br\s*\/?>/gi, ' ').replace(/<[^>]+>/g, '').replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/\s+/g, ' ').trim();

// 한국 시간 기준 오늘 (새벽 5시 전이면 전날)
function today(nowMs) {
  const k = new Date(nowMs + KST - 5 * 3600 * 1000);
  return Date.UTC(k.getUTCFullYear(), k.getUTCMonth(), k.getUTCDate());
}
const DAY = 864e5;
const pad = n => String(n).padStart(2, '0');
const ymd = ms => { const d = new Date(ms); return d.getUTCFullYear() + pad(d.getUTCMonth() + 1) + pad(d.getUTCDate()); };

// "M.D" -> 오늘에서 가장 가까운 해의 날짜(UTC 자정 ms)
function dateOf(text, t0) {
  const q = String(text || '').trim().split('.');
  if (q.length !== 2) return null;
  const m = +q[0], d = +q[1];
  if (!(m >= 1 && m <= 12 && d >= 1 && d <= 31)) return null;
  const y = new Date(t0).getUTCFullYear();
  let best = null;
  [y - 1, y, y + 1].forEach(yy => { const ms = Date.UTC(yy, m - 1, d); if (best == null || Math.abs(ms - t0) < Math.abs(best - t0)) best = ms; });
  return best;
}

function esc(s) { return String(s).replace(/\\/g, '\\\\').replace(/;/g, '\\;').replace(/,/g, '\\,').replace(/\r?\n/g, '\\n'); }
function fold(line) {
  const buf = Buffer.from(line, 'utf8');
  if (buf.length <= 74) return line;
  const out = []; let i = 0, first = true;
  while (i < buf.length) {
    let n = first ? 74 : 73;
    if (i + n >= buf.length) n = buf.length - i;
    else while (n > 0 && (buf[i + n] & 0xC0) === 0x80) n--;
    out.push((first ? '' : ' ') + buf.slice(i, i + n).toString('utf8'));
    i += n; first = false;
  }
  return out.join('\r\n');
}
function hash(s) { let h = 5381; for (let i = 0; i < s.length; i++) h = ((h << 5) + h + s.charCodeAt(i)) | 0; return (h >>> 0).toString(36); }

function buildEvents(db, nowMs) {
  const t0 = today(nowMs);
  const tags = arr(parse(db.plannerTags));
  const P = parse(db.plannerData) || {};
  const tracker = parse(db.trackerData) || {};
  const ev = [];

  // 1) 트래커 회독: 막대 하나 = 그 날짜에 한 단원 범위를 회독
  const data = tracker.data || {};
  Object.keys(data).forEach(sub => arr(data[sub] && data[sub].cycles).forEach(cy => {
    const cn = cy.num != null ? String(cy.num) : '';
    arr(cy.cats).forEach(cat => {
      const topics = arr(cat.topics);
      arr(cat.sessions).forEach(se => arr(se.bars).forEach(b => {
        const d = dateOf(b.text, t0); if (d == null) return;
        if (d < t0 - 60 * DAY || d > t0 + 60 * DAY) return;
        const a = topics[b.start], z = topics[b.end];
        const range = a ? strip(a.name) + (z && b.end > b.start ? ' ~ ' + strip(z.name) : '') : '';
        const title = sub + (cn ? ' C' + cn : '') + ' · ' + strip(cat.name) + (range ? ' ' + range : '');
        ev.push({ d, title, key: 'T|' + sub + '|' + cn + '|' + strip(cat.name) + '|' + b.start + '|' + b.end + '|' + b.text });
      }));
    });
  }));

  // 2) 플래너 공부계획: 항목 하나 = 하루짜리 일정, 완료(형광펜)면 앞에 ✓
  Object.keys(P).forEach(k => {
    const d = dateOf(k, t0); if (d == null) return;
    if (d < t0 - 7 * DAY || d > t0 + 30 * DAY) return;
    arr(P[k] && P[k].items).forEach((it, i) => {
      const tg = tags.find(x => x.id === it.tag) || {};
      const nm = strip(tg.name || '');
      const subs = arr(it.subItems);
      const txt = strip(it.text);
      const done = !!it.hl || (subs.length > 0 && subs.every(s => s.hl));
      if (txt) ev.push({ d, title: (done ? '✓ ' : '') + (nm ? nm + ' ' : '') + txt, key: 'P|' + k + '|' + i + '|' + txt });
      subs.forEach((s, j) => { const st = strip(s.text); if (st) ev.push({ d, title: (s.hl ? '✓ ' : '') + (nm ? nm + ' ' : '') + (txt ? txt + ' · ' : '') + st, key: 'P|' + k + '|' + i + '|' + j + '|' + st }); });
    });
  });
  return ev;
}

function buildIcs(db, nowMs) {
  const stamp = new Date(nowMs).toISOString().replace(/[-:]/g, '').replace(/\.\d+/, '');
  const L = ['BEGIN:VCALENDAR', 'VERSION:2.0', 'PRODID:-//desk//index cal//KO', 'CALSCALE:GREGORIAN', 'METHOD:PUBLISH',
    'X-WR-CALNAME:DESK 공부', 'X-WR-TIMEZONE:Asia/Seoul', 'REFRESH-INTERVAL;VALUE=DURATION:PT1H', 'X-PUBLISHED-TTL:PT1H'];
  const seen = new Set();
  buildEvents(db, nowMs).forEach(e => {
    const uid = hash(e.key) + '@desk';
    if (seen.has(uid)) return; seen.add(uid);
    L.push('BEGIN:VEVENT', 'UID:' + uid, 'DTSTAMP:' + stamp,
      'DTSTART;VALUE=DATE:' + ymd(e.d), 'DTEND;VALUE=DATE:' + ymd(e.d + DAY),
      'SUMMARY:' + esc(e.title), 'TRANSP:TRANSPARENT', 'END:VEVENT');
  });
  L.push('END:VCALENDAR');
  return L.map(fold).join('\r\n') + '\r\n';
}

async function get(k) {
  const r = await fetch(DB + k + '.json');
  if (!r.ok) throw new Error(k + ' ' + r.status);
  return r.json();
}

module.exports = async (req, res) => {
  try {
    const [plannerData, plannerTags, trackerData] = await Promise.all([get('plannerData'), get('plannerTags'), get('trackerData')]);
    const ics = buildIcs({ plannerData, plannerTags, trackerData }, Date.now());
    res.setHeader('Content-Type', 'text/calendar; charset=utf-8');
    res.setHeader('Cache-Control', 's-maxage=300, stale-while-revalidate=600');
    res.status(200).send(ics);
  } catch (e) {
    res.status(502).setHeader('Content-Type', 'text/plain; charset=utf-8');
    res.send('불러오기 실패: ' + (e && e.message || e));
  }
};
module.exports.buildIcs = buildIcs;
