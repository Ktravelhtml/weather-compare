// 天気比較アプリ HTTP サーバー（Node 標準モジュールのみ）
const http = require('http');
const fs = require('fs');
const path = require('path');
const { fetchAll } = require('./lib/scrapers');
const { fetchNews } = require('./lib/news');
const { fetchArticle } = require('./lib/article');
const { CITIES, getCity } = require('./lib/cities');

const PORT = Number(process.env.PORT) || 3000;
const AI_ENGINE_URL = (process.env.AI_ENGINE_URL || 'http://sorakurabe-ai:8090').replace(/\/+$/, '');
const PRIVATE_AI_FORECAST_ENABLED = !['0', 'false', 'no'].includes(
  String(process.env.PRIVATE_AI_FORECAST_ENABLED || 'true').toLowerCase()
);
const PUBLIC_DIR = path.resolve(__dirname, 'public');

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.ico': 'image/x-icon',
};

// 動作確認用: SIMULATE_FAIL=yahoo node server.js で指定サイトを失敗扱いにする（カンマ区切り可）
const SIMULATE_FAIL = (process.env.SIMULATE_FAIL || '').split(',').map((s) => s.trim()).filter(Boolean);
function simulateFailure(data) {
  if (!SIMULATE_FAIL.length) return data;
  const sources = { ...data.sources };
  for (const key of SIMULATE_FAIL) {
    if (sources[key]) {
      sources[key] = { ...sources[key], ok: false, error: 'HTTP 503（テスト用の擬似失敗）', location: null, current: null, days: [] };
    }
  }
  return { ...data, sources };
}

// 動作確認用: SIMULATE_NEWS_FAIL=tenki node server.js で指定ニュースソースを失敗扱いにする（カンマ区切り可）
const SIMULATE_NEWS_FAIL = (process.env.SIMULATE_NEWS_FAIL || '').split(',').map((s) => s.trim()).filter(Boolean);
function simulateNewsFailure(data) {
  if (!SIMULATE_NEWS_FAIL.length || !data || !data.sources) return data;
  if (Array.isArray(data.sources)) {
    const sources = data.sources.map((s) =>
      SIMULATE_NEWS_FAIL.includes(s.key)
        ? { ...s, ok: false, items: [], error: 'HTTP 503（テスト用の擬似失敗）' }
        : s
    );
    return { ...data, sources };
  }
  const sources = { ...data.sources };
  for (const key of SIMULATE_NEWS_FAIL) {
    if (sources[key]) {
      sources[key] = { ...sources[key], ok: false, items: [], error: 'HTTP 503（テスト用の擬似失敗）' };
    }
  }
  return { ...data, sources };
}

function sendJson(res, status, body) {
  const json = JSON.stringify(body);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
  });
  res.end(json);
}

function sendText(res, status, text) {
  res.writeHead(status, { 'Content-Type': 'text/plain; charset=utf-8' });
  res.end(text);
}

function serveStatic(req, res, pathname) {
  let rel;
  try {
    rel = decodeURIComponent(pathname);
  } catch {
    return sendText(res, 400, 'Bad Request');
  }
  if (rel.includes('\0')) return sendText(res, 400, 'Bad Request');
  if (rel === '/' || rel === '') rel = '/index.html';

  const filePath = path.resolve(PUBLIC_DIR, '.' + rel);
  // public の外に出るパスは拒否
  if (filePath !== PUBLIC_DIR && !filePath.startsWith(PUBLIC_DIR + path.sep)) {
    return sendText(res, 403, 'Forbidden');
  }

  fs.stat(filePath, (err, stat) => {
    if (err || !stat.isFile()) return sendText(res, 404, 'Not Found');
    const type = MIME[path.extname(filePath).toLowerCase()] || 'application/octet-stream';
    res.writeHead(200, { 'Content-Type': type, 'Content-Length': stat.size, 'Cache-Control': 'no-cache' });
    if (req.method === 'HEAD') return res.end();
    fs.createReadStream(filePath).pipe(res);
  });
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
  const { pathname } = url;

  if (req.method !== 'GET' && req.method !== 'HEAD') {
    res.setHeader('Allow', 'GET, HEAD');
    return sendText(res, 405, 'Method Not Allowed');
  }

  if (pathname === '/api/cities') {
    return sendJson(res, 200, { cities: CITIES.map((c) => ({ id: c.id, name: c.name })) });
  }

  if (pathname === '/api/weather') {
    try {
      const city = getCity(url.searchParams.get('city')); // 不明な city は tokyo
      // force はあえて公開しない（各サイトへのアクセスを5分に1回までに保つ）
      const data = simulateFailure(await fetchAll(city.id));
      return sendJson(res, 200, data);
    } catch (e) {
      console.error('[api/weather]', e);
      return sendJson(res, 500, { error: e?.message || String(e) });
    }
  }

  if (pathname === '/api/news') {
    try {
      const data = simulateNewsFailure(await fetchNews());
      return sendJson(res, 200, data);
    } catch (e) {
      console.error('[api/news]', e);
      return sendJson(res, 500, { error: e?.message || String(e) });
    }
  }

  if (pathname === '/api/article') {
    const target = url.searchParams.get('url');
    try {
      return sendJson(res, 200, await fetchArticle(target));
    } catch (e) {
      return sendJson(res, 400, { error: e?.message || String(e) });
    }
  }

  if (pathname === '/api/ai-forecast') {
    const city = getCity(url.searchParams.get('city'));
    if (!PRIVATE_AI_FORECAST_ENABLED) {
      return sendJson(res, 200, {
        enabled: false,
        city: { id: city.id, name: city.name },
        forecasts: [],
      });
    }
    try {
      const r = await fetch(`${AI_ENGINE_URL}/ai-forecast?city=${encodeURIComponent(city.id)}`, {
        signal: AbortSignal.timeout(8000),
      });
      const body = await r.json();
      return sendJson(res, r.status, body);
    } catch (e) {
      return sendJson(res, 503, { error: `AIエンジン接続エラー: ${e?.message || String(e)}` });
    }
  }

  if (pathname === '/api/ai-full') {
    if (!PRIVATE_AI_FORECAST_ENABLED) {
      return sendJson(res, 200, { enabled: false });
    }
    const qs = new URLSearchParams();
    for (const k of ['lat', 'lon', 'city']) {
      const v = url.searchParams.get(k);
      if (v !== null && v !== '') qs.set(k, v);
    }
    try {
      const r = await fetch(`${AI_ENGINE_URL}/ai-full?${qs.toString()}`, {
        signal: AbortSignal.timeout(15000),
      });
      const body = await r.json();
      return sendJson(res, r.status, body);
    } catch (e) {
      return sendJson(res, 503, { enabled: false, error: `AIエンジン接続エラー: ${e?.message || String(e)}` });
    }
  }

  if (pathname === '/api/scoreboard') {
    const city = getCity(url.searchParams.get('city'));
    const days = Number(url.searchParams.get('days')) || 30;
    const lead = Number(url.searchParams.get('lead') ?? 1);
    try {
      const r = await fetch(
        `${AI_ENGINE_URL}/scoreboard?city=${encodeURIComponent(city.id)}&days=${encodeURIComponent(days)}&lead=${encodeURIComponent(lead)}`,
        { signal: AbortSignal.timeout(8000) }
      );
      const body = await r.json();
      return sendJson(res, r.status, body);
    } catch (e) {
      return sendJson(res, 503, { error: `AIエンジン接続エラー: ${e?.message || String(e)}` });
    }
  }

  if (pathname === '/api/ai-status') {
    try {
      const r = await fetch(`${AI_ENGINE_URL}/status`, { signal: AbortSignal.timeout(5000) });
      const body = await r.json();
      return sendJson(res, r.status, body);
    } catch (e) {
      return sendJson(res, 503, { ok: false, error: e?.message || String(e) });
    }
  }

  if (pathname.startsWith('/api/')) return sendJson(res, 404, { error: 'Not Found' });

  return serveStatic(req, res, pathname);
});

server.listen(PORT, () => {
  console.log(`ソラクラベ: http://localhost:${PORT}`);
});
