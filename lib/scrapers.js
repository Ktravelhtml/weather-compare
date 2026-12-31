// 3サイトの公開天気ページを取得して、同じ形の JSON に正規化する。
// 依存パッケージなし（Node 18+ の global fetch を使用）。
const { getCity, SOURCES } = require('./cities');

const UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ' +
  '(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
const TTL_MS = 5 * 60 * 1000; // 5分キャッシュ（各サイトへのアクセスは最大12回/時）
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

function num(v) {
  if (v === null || v === undefined) return null;
  const m = String(v).match(/-?\d+(?:\.\d+)?/);
  return m ? Number(m[0]) : null;
}

function parsePercent(html) {
  const t = clean(html);
  if (!t || t.includes('---') || t.includes('--')) return null;
  return num(t);
}

function emojiFor(text = '') {
  if (/雷/.test(text)) return '⛈️';
  if (/雪/.test(text)) return '❄️';
  if (/雨/.test(text)) return '🌧️';
  if (/曇/.test(text)) return '☁️';
  if (/晴/.test(text)) return '☀️';
  if (/霧/.test(text)) return '🌫️';
  return '🌡️';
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

/* ---------------- tenki.jp ---------------- */

function parseTenki(html) {
  const pick = (re) => {
    const m = html.match(re);
    return m ? m[1] : null;
  };

  const current = {
    temp: num(pick(/amedas_temp"?\s*:\s*"(-?[\d.]+)"/)),
    humidity: num(pick(/live_humidity"?\s*:\s*"(\d+)"/)),
    pressure: num(pick(/live_pressure"?\s*:\s*"([\d.]+)"/)),
    wind: num(pick(/amedas_wind_speed"?\s*:\s*"([\d.]+)"/)),
    weather: pick(/live_weather_telop"?\s*:\s*"([^"]+)"/),
    observedAt: null,
  };

  const days = [];
  for (const [cls, label] of [['today-weather', '今日'], ['tomorrow-weather', '明日']]) {
    const start = html.indexOf(`<section class="${cls}"`);
    if (start < 0) continue;
    const end = html.indexOf('</section>', start);
    const sec = html.slice(start, end > 0 ? end : start + 9000);

    const dateText = clean((sec.match(/class="date-box">([\s\S]*?)<\/div>/) || [])[1] || '');
    const dm = dateText.match(/(\d{1,2})月(\d{1,2})日/);
    const weather = clean((sec.match(/class="weather-telop">([\s\S]*?)<\/p>/) || [])[1] || '');

    const high = num((sec.match(/class="high-temp temp">\s*<span class="value">(-?\d+)/) || [])[1]);
    const low = num((sec.match(/class="low-temp temp">\s*<span class="value">(-?\d+)/) || [])[1]);

    const precip = [];
    const pr = sec.match(/<tr class="rain-probability">([\s\S]*?)<\/tr>/);
    if (pr) {
      for (const m of pr[1].matchAll(/<td>([\s\S]*?)<\/td>/g)) precip.push(parsePercent(m[1]));
    }

    days.push({
      label,
      date: dm ? `${Number(dm[1])}/${Number(dm[2])}` : null,
      weather,
      high,
      low,
      precip,
      precipLabels: ['00-06', '06-12', '12-18', '18-24'],
      emoji: emojiFor(weather),
    });
  }

  const title = clean((html.match(/<title>([^<]*)<\/title>/) || [])[1] || '');
  const location = title.split('の今日明日の天気')[0] || null;

  if (!days.length) throw new Error('予報データを抽出できませんでした');
  return { location, current, days };
}

/* ---------------- Yahoo!天気 ---------------- */

function parseYahoo(html) {
  const title = clean((html.match(/<title>([^<]*)<\/title>/) || [])[1] || '');
  const location = title.split('の天気')[0] || null;

  const blockMatch = html.match(/<div class="forecastCity">([\s\S]*?)<!--\s*\/forecastToday/);
  const block = blockMatch ? blockMatch[1] : html;

  const anchors = [...block.matchAll(/<p class="date">([\s\S]*?)<\/p>/g)];
  if (!anchors.length) throw new Error('予報データを抽出できませんでした');

  const days = [];
  for (let i = 0; i < anchors.length; i++) {
    const chunk = block.slice(anchors[i].index, i + 1 < anchors.length ? anchors[i + 1].index : block.length);
    const dateText = clean(anchors[i][1]);
    const dm = dateText.match(/(\d{1,2})月(\d{1,2})日/);

    const weather =
      (chunk.match(/<p class="pict">[\s\S]*?alt="([^"]*)"/) || [])[1] ||
      clean((chunk.match(/<p class="pict">([\s\S]*?)<\/p>/) || [])[1] || '');

    const high = num((chunk.match(/class="high"><em>(-?\d+)<\/em>/) || [])[1]);
    const low = num((chunk.match(/class="low"><em>(-?\d+)<\/em>/) || [])[1]);

    const precip = [];
    const pr = chunk.match(/<tr class="precip">([\s\S]*?)<\/tr>/);
    if (pr) {
      for (const m of pr[1].matchAll(/<td>([\s\S]*?)<\/td>/g)) precip.push(parsePercent(m[1]));
    }

    const wind = clean((chunk.match(/<dt>風：<\/dt>\s*<dd>([^<]*)<\/dd>/) || [])[1] || '');
    const wave = clean((chunk.match(/<dt>波：<\/dt>\s*<dd>([^<]*)<\/dd>/) || [])[1] || '');

    days.push({
      label: i === 0 ? '今日' : i === 1 ? '明日' : '明後日',
      date: dm ? `${dm[1]}/${dm[2]}` : null,
      weather,
      high,
      low,
      precip,
      precipLabels: ['00-06', '06-12', '12-18', '18-24'],
      emoji: emojiFor(weather),
      wind,
      wave,
    });
  }

  // Yahoo の予報ページには現在の観測値がない
  return { location, current: null, days };
}

/* ---------------- Weathernews ---------------- */

function parseWeathernews(html) {
  const title = clean((html.match(/<title>([^<]*)<\/title>/) || [])[1] || '');
  const location = title.split('の天気予報')[0] || null;

  // 現在の観測値
  const obs = {};
  for (const m of html.matchAll(
    /<li class="obs_block">\s*<p class="title">([^<]+)<\/p>[\s\S]*?<p class="value">([^<]+)<\/p>/g
  )) {
    obs[clean(m[1])] = num(clean(m[2]));
  }

  const firstObs = html.indexOf('<li class="obs_block">');
  let currentWeather = '';
  if (firstObs > 0) {
    const fig = html.lastIndexOf('<figcaption', firstObs);
    if (fig > 0) currentWeather = clean((html.slice(fig).match(/<figcaption[^>]*>([\s\S]*?)<\/figcaption>/) || [])[1] || '');
  }

  const current = {
    temp: obs['気温'] ?? null,
    humidity: obs['湿度'] ?? null,
    pressure: obs['気圧'] ?? null,
    wind: obs['風'] ?? null,
    weather: currentWeather || null,
    observedAt: null,
  };

  // 今日以降の日別カード（h3 の日付を見出しに使う）
  const heads = [...html.matchAll(/<h3[^>]*>([\s\S]*?)<\/h3>/g)]
    .filter((m) => /\d{1,2}月\d{1,2}日/.test(m[1]))
    .map((m) => ({ index: m.index, text: clean(m[1]) }));

  const todayIdx = heads.findIndex((h) => h.text.includes('今日'));
  const startIdx = todayIdx >= 0 ? todayIdx : 0;

  const days = [];
  for (let i = startIdx; i < heads.length && days.length < 3; i++) {
    const chunk = html.slice(heads[i].index, i + 1 < heads.length ? heads[i + 1].index : heads[i].index + 9000);
    const dm = heads[i].text.match(/(\d{1,2})月(\d{1,2})日/);
    const weather =
      clean((chunk.match(/<p class="status pc">([^<]*)<\/p>/) || [])[1] || '') ||
      clean((chunk.match(/<figcaption[^>]*>([\s\S]*?)<\/figcaption>/) || [])[1] || '');

    const high = num((chunk.match(/<div class="high">\s*<dt>最高<\/dt>\s*<dd>(-?\d+)℃/) || [])[1]);
    const low = num((chunk.match(/<div class="low">\s*<dt>最低<\/dt>\s*<dd>(-?\d+)℃/) || [])[1]);
    if (!dm || high === null) continue;

    const precip = [];
    const pr = chunk.match(/<table class="precipitation">([\s\S]*?)<\/table>/);
    if (pr) {
      for (const m of pr[1].matchAll(/<span>(\d+)<span class="unit">%<\/span><\/span>/g)) {
        precip.push(Number(m[1]));
      }
    }

    days.push({
      label: days.length === 0 ? '今日' : days.length === 1 ? '明日' : '明後日',
      date: `${dm[1]}/${dm[2]}`,
      weather,
      high,
      low,
      precip,
      precipLabels: precip.length === 2 ? ['午前', '午後'] : ['00-06', '06-12', '12-18', '18-24'],
      emoji: emojiFor(weather),
    });
  }

  if (!days.length) throw new Error('予報データを抽出できませんでした');
  return { location, current, days };
}

/* ---------------- 集約 ---------------- */

const PARSERS = {
  weathernews: parseWeathernews,
  yahoo: parseYahoo,
  tenki: parseTenki,
};

async function fetchSource(key, city) {
  const meta = SOURCES[key];
  const url = meta.url(city);
  try {
    const html = await fetchText(url);
    const parsed = PARSERS[key](html);
    return { key, name: meta.name, color: meta.color, url, ok: true, ...parsed };
  } catch (e) {
    return {
      key,
      name: meta.name,
      color: meta.color,
      url,
      ok: false,
      error: e.message || String(e),
      location: null,
      current: null,
      days: [],
    };
  }
}

function buildSummary(sources) {
  const highs = [];
  const lows = [];
  for (const s of Object.values(sources)) {
    if (!s.ok || !s.days.length) continue;
    const today = s.days[0];
    if (today.high !== null) highs.push(today.high);
    if (today.low !== null) lows.push(today.low);
  }
  return {
    high: highs.length ? { min: Math.min(...highs), max: Math.max(...highs), spread: Math.max(...highs) - Math.min(...highs) } : null,
    low: lows.length ? { min: Math.min(...lows), max: Math.max(...lows), spread: Math.max(...lows) - Math.min(...lows) } : null,
  };
}

function jstDateKey() {
  return new Date(Date.now() + 9 * 3600 * 1000).toISOString().slice(0, 10);
}

async function fetchAll(cityId, { force = false } = {}) {
  const city = getCity(cityId);
  const cacheKey = `${jstDateKey()}|${city.id}`;
  const hit = cache.get(cacheKey);
  if (!force && hit && Date.now() - hit.at < TTL_MS) {
    return { ...hit.data, cached: true };
  }

  const results = await Promise.allSettled([
    fetchSource('weathernews', city),
    fetchSource('yahoo', city),
    fetchSource('tenki', city),
  ]);

  const sources = {};
  for (const r of results) {
    if (r.status === 'fulfilled') sources[r.value.key] = r.value;
    else {
      // fetchSource 内で catch しているので通常ここには来ない
      sources.unknown = { ok: false, error: r.reason?.message || String(r.reason) };
    }
  }

  const data = {
    city: { id: city.id, name: city.name },
    fetchedAt: new Date().toISOString(),
    cached: false,
    sources,
    summary: buildSummary(sources),
  };
  cache.set(cacheKey, { at: Date.now(), data });
  return data;
}

module.exports = { fetchAll, parseTenki, parseYahoo, parseWeathernews };
