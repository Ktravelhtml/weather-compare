// ウェザーニュース / tenki.jp のニュース・コラム見出しを取得する。
// 本文は取らず、一覧ページから「見出し・URL・日時・種別」だけを抜く。
// 依存パッケージなし（Node 18+ の global fetch を使用）。
const UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ' +
  '(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
const TTL_MS = 10 * 60 * 1000; // 10分キャッシュ
const cache = new Map();

/* ---------------- helpers ---------------- */

function clean(s = '') {
  return s
    .replace(/<script[\s\S]*?<\/script>/gi, ' ')
    .replace(/<style[\s\S]*?<\/style>/gi, ' ')
    .replace(/<[^>]*>/g, ' ')
    .replace(/&nbsp;/g, ' ')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#(\d+);/g, (_, n) => String.fromCharCode(Number(n)))
    .replace(/\s+/g, ' ')
    .trim();
}

function cleanTitle(s = '') {
  return clean(s)
    .replace(/\s*NEW!?\s*$/i, '')
    .trim();
}

function absolute(url, base) {
  try {
    return new URL(url, base).toString();
  } catch {
    return url;
  }
}

// tenki の "12/10(Thu)17:00" は年がないので、現在時刻から補う。
function inferYear(month, day) {
  const now = new Date();
  const y = now.getFullYear();
  // 12月に見た「1/5」は来年、1月に見た「12/28」は去年とみなす
  if (now.getMonth() === 11 && month <= 2) return y + 1;
  if (now.getMonth() === 0 && month >= 11) return y - 1;
  return y;
}

function toIso(month, day, hour = 0, minute = 0) {
  const y = inferYear(month, day);
  const pad = (n) => String(n).padStart(2, '0');
  return `${y}-${pad(month)}-${pad(day)}T${pad(hour)}:${pad(minute)}:00+09:00`;
}

function parseTenkiDate(text) {
  const s = String(text);
  // 2026/12/10 （コラムは日付のみ）
  const full = s.match(/(\d{4})\/(\d{1,2})\/(\d{1,2})/);
  if (full) {
    const pad = (n) => String(n).padStart(2, '0');
    return `${full[1]}-${pad(full[2])}-${pad(full[3])}T00:00:00+09:00`;
  }
  // 12/10(Thu)17:00
  const m = s.match(/(\d{1,2})\/(\d{1,2})(?:\([^)]*\))?\s*(\d{1,2}):(\d{2})/);
  if (!m) return null;
  return toIso(Number(m[1]), Number(m[2]), Number(m[3]), Number(m[4]));
}

function parseWnDate(text) {
  // 2026.12.10 16:01
  const m = String(text).match(/(\d{4})\.(\d{1,2})\.(\d{1,2})\s+(\d{1,2}):(\d{2})/);
  if (!m) return null;
  const pad = (n) => String(n).padStart(2, '0');
  return `${m[1]}-${pad(m[2])}-${pad(m[3])}T${pad(m[4])}:${m[5]}:00+09:00`;
}

async function fetchText(url) {
  const res = await fetch(url, {
    headers: { 'User-Agent': UA, 'Accept-Language': 'ja,en;q=0.9' },
    redirect: 'follow',
    signal: AbortSignal.timeout(15000),
  });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return await res.text();
}

/* ---------------- parsers ---------------- */

function extractImage(body, base) {
  const m =
    body.match(/<img[^>]+(?:data-src|data-original|src)="([^"]+)"/i) ||
    body.match(/<img[^>]+src='([^']+)'/i);
  if (!m || !m[1] || m[1].startsWith('data:')) return null;
  return absolute(m[1], base);
}

// ウェザーニュース: /news/YYYYMM/ID/ のカード
function parseWeathernews(html) {
  const items = [];
  const seen = new Set();
  const re = /<a href="(\/news\/\d{6}\/\d+\/)"[^>]*>([\s\S]*?)<\/a>/g;
  let m;
  while ((m = re.exec(html))) {
    const url = m[1];
    if (seen.has(url)) continue;
    const body = m[2];
    const title = cleanTitle((body.match(/<p data-text="title">([\s\S]*?)<\/p>/) || [])[1] || '');
    if (!title) continue;
    seen.add(url);
    items.push({
      source: 'weathernews',
      kind: 'news',
      title,
      url: absolute(url, 'https://weathernews.jp'),
      date: parseWnDate(clean((body.match(/<p data-text="date">([\s\S]*?)<\/p>/) || [])[1] || '')),
      category: clean((body.match(/<p data-tag="[^"]*">([\s\S]*?)<\/p>/) || [])[1] || '') || null,
      image: extractImage(body, 'https://weathernews.jp'),
    });
  }
  if (!items.length) throw new Error('ニュースを抽出できませんでした');
  return items;
}

// tenki.jp: 一覧 ul の中の <a> をまとめて読む共通パーサー
function parseTenkiList(html, listMarker, kind, base, extra) {
  const start = html.indexOf(listMarker);
  if (start < 0) throw new Error('一覧が見つかりませんでした');
  const end = html.indexOf('</ul>', start);
  const block = html.slice(start, end > 0 ? end : start + 20000);

  const items = [];
  const seen = new Set();
  const re = /<a href="([^"]+)"[^>]*>([\s\S]*?)<\/a>/g;
  let m;
  while ((m = re.exec(block))) {
    const href = m[1];
    const body = m[2];
    const title = cleanTitle((body.match(/<p class="title">([\s\S]*?)<\/p>/) || [])[1] || '');
    if (!title || seen.has(href)) continue;
    seen.add(href);
    items.push({
      source: 'tenki',
      kind,
      title,
      url: absolute(href, base),
      date: parseTenkiDate(clean((body.match(/<span class="date-time">([\s\S]*?)<\/span>/) || [])[1] || '')),
      category:
        clean(
          (body.match(/<span class="label">([\s\S]*?)<\/span>/) ||
            body.match(/<span class="type">([\s\S]*?)<\/span>/) ||
            [])[1] || ''
        ) || null,
      image: extractImage(body, base),
      ...extra,
    });
  }
  if (!items.length) throw new Error('記事を抽出できませんでした');
  return items;
}

/* ---------------- 取得元の定義 ---------------- */

const FEEDS = [
  {
    key: 'weathernews',
    label: 'ウェザーニュース',
    url: 'https://weathernews.jp/news/',
    parse: parseWeathernews,
  },
  {
    key: 'tenki-news',
    source: 'tenki',
    label: 'tenki.jp 放送局ニュース',
    url: 'https://tenki.jp/news/',
    parse: (html) =>
      parseTenkiList(html, 'news-entries-list', 'news', 'https://tenki.jp'),
  },
  {
    key: 'tenki-forecaster',
    source: 'tenki',
    label: 'tenki.jp 予報士解説',
    url: 'https://tenki.jp/forecaster/',
    parse: (html) =>
      parseTenkiList(html, 'forecaster-diary-entries-list', 'forecaster', 'https://tenki.jp'),
  },
  {
    key: 'tenki-suppl',
    source: 'tenki',
    label: 'tenki.jp 季節・暮らし',
    url: 'https://tenki.jp/suppl/entries/',
    parse: (html) =>
      parseTenkiList(html, 'suppl-entries-list', 'column', 'https://tenki.jp'),
  },
];

async function fetchFeed(feed) {
  try {
    const html = await fetchText(feed.url);
    return { feed, ok: true, items: feed.parse(html).slice(0, 5) };
  } catch (e) {
    return { feed, ok: false, items: [], error: e.message || String(e) };
  }
}

function sortByDate(items) {
  return items
    .slice()
    .sort((a, b) => String(b.date || '').localeCompare(String(a.date || '')));
}

async function fetchNews({ force = false } = {}) {
  const hit = cache.get('news');
  if (!force && hit && Date.now() - hit.at < TTL_MS) {
    return { ...hit.data, cached: true };
  }

  const results = await Promise.all(FEEDS.map(fetchFeed));

  const sources = {
    weathernews: { key: 'weathernews', label: 'ウェザーニュース', ok: false, items: [] },
    tenki: { key: 'tenki', label: 'tenki.jp', ok: false, items: [] },
  };

  for (const r of results) {
    const sourceKey = r.feed.source || r.feed.key;
    const s = sources[sourceKey];
    if (r.ok) {
      s.ok = true;
      s.items.push(...r.items);
    } else {
      s.errors = [...(s.errors || []), { feed: r.feed.key, error: r.error }];
    }
  }

  for (const s of Object.values(sources)) {
    // 種別（ニュース/解説/コラム）ごとに上位3件を残し、偏りを防ぐ
    const byKind = new Map();
    for (const it of sortByDate(s.items)) {
      const list = byKind.get(it.kind) || [];
      if (list.length < 3) list.push(it);
      byKind.set(it.kind, list);
    }
    s.items = sortByDate([...byKind.values()].flat());
    delete s.errors;
    if (!s.items.length) s.ok = false;
  }

  const items = sortByDate([
    ...sources.weathernews.items.map((i) => ({ ...i, sourceLabel: 'ウェザーニュース' })),
    ...sources.tenki.items.map((i) => ({ ...i, sourceLabel: 'tenki.jp' })),
  ]).slice(0, 15);

  const data = {
    fetchedAt: new Date().toISOString(),
    cached: false,
    sources,
    items,
  };
  cache.set('news', { at: Date.now(), data });
  return data;
}

module.exports = { fetchNews, parseWeathernews };
