// 記事ページを取得し、本文だけを広告なしHTMLに整形する。
// 許可ホストは weathernews.jp / tenki.jp（サブドメイン可）のみ（SSRF対策）。
const UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ' +
  '(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
const TTL_MS = 10 * 60 * 1000;
const cache = new Map();

function cleanText(s = '') {
  return s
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

function escapeAttr(s = '') {
  return String(s).replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

function validateAndClassify(rawUrl) {
  if (!rawUrl || typeof rawUrl !== 'string') throw new Error('URLが指定されていません');
  let u;
  try {
    u = new URL(rawUrl);
  } catch {
    throw new Error('不正なURLです');
  }
  if (u.protocol !== 'http:' && u.protocol !== 'https:') {
    throw new Error('http/https のURLのみ許可されています');
  }
  const host = u.hostname.toLowerCase();
  const isWn = host === 'weathernews.jp' || host.endsWith('.weathernews.jp');
  const isTenki = host === 'tenki.jp' || host.endsWith('.tenki.jp');
  if (!isWn && !isTenki) {
    throw new Error('許可されていないホストです');
  }
  let kind = 'news';
  if (isTenki) {
    if (u.pathname.includes('/forecaster/')) kind = 'forecaster';
    else if (u.pathname.includes('/suppl/') || u.pathname.includes('/column/')) kind = 'column';
  }
  return { url: u.toString(), source: isWn ? 'weathernews' : 'tenki', kind };
}

function extractBodyRange(rawHtml, source, kind) {
  const startMarkers =
    source === 'weathernews'
      ? ['<h1']
      : kind === 'forecaster'
        ? ['<h2 class="forecaster-article-h2"']
        : kind === 'column'
          ? ['<h2 class="suppl-article-h2"']
          : ['<div class="news-article-body"'];

  const endMarkers =
    source === 'weathernews'
      ? ['<section class="newslist']
      : kind === 'forecaster'
        ? ['<section class="forecaster-article-link-entries-wrap"', '<div class="forecaster-article-profile-wrap"']
        : kind === 'column'
          ? ['<div class="previous-article', '<section class="suppl-article-link-entries"', '<div class="suppl-article-profile-wrap"']
          : ['<div class="previous-article', '<div class="news-profile'];

  let start = -1;
  for (const m of startMarkers) {
    const idx = rawHtml.indexOf(m);
    if (idx >= 0) { start = idx; break; }
  }
  if (start < 0) {
    const bodyMatch = rawHtml.match(/<body[^>]*>/i);
    start = bodyMatch ? bodyMatch.index + bodyMatch[0].length : 0;
  }

  let end = -1;
  for (const m of endMarkers) {
    const idx = rawHtml.indexOf(m, start + 1);
    if (idx > start && (end < 0 || idx < end)) end = idx;
  }
  if (end < 0) end = Math.min(rawHtml.length, start + 60000);

  return rawHtml.slice(start, end);
}

function extractYoutubeIds(rawHtml) {
  const m = rawHtml.match(/youtube_watch_id_entries\s*=\s*\[([^\]]*)\]/);
  if (!m) return [];
  const ids = [];
  const re = /['"]([^'"]*)['"]/g;
  let mm;
  while ((mm = re.exec(m[1]))) ids.push(mm[1].trim());
  return ids;
}

const AD_HIDE_CSS = `
header, footer, nav, aside,
.globalHeader, .footer, .breadcrumb, .main-menu, .main-link,
.ads-atf, .ad, [class*="ad-"], [class*="ads"],
[id^="topics_"], [id^="taboola"],
[class*="share"], [class*="sns"], [class*="ranking"], [class*="recommend"],
[class*="related"], [class*="banner"], [class*="pickup"], [class*="profile"],
[class*="author-box"], [class*="link-entries"], [class*="sub-column"],
[class*="newslist"], [class*="previous-article"], [class*="next-article"],
[data-component="a-share"], [data-content="tag"],
.forecaster-author-box, .forecaster-preferred-source,
.forecaster-article-link-entries-wrap, .forecaster-article-profile-wrap,
.suppl-article-link-entries, .suppl-article-profile-wrap,
.suppl-author-article-list-wrap, .common-sub-column-entries-square,
.related-photos {
  display: none !important;
}`;

function cleanArticleHtml(rawHtml, baseUrl, source, kind) {
  const ytIds = extractYoutubeIds(rawHtml);
  let body = extractBodyRange(rawHtml, source, kind);

  // タイトル抽出
  const titleMatch =
    source === 'weathernews'
      ? body.match(/<h1[^>]*>([\s\S]*?)<\/h1>/i)
      : body.match(/<h2[^>]*>([\s\S]*?)<\/h2>/i) || rawHtml.match(/<h1[^>]*>([\s\S]*?)<\/h1>/i) || rawHtml.match(/<title[^>]*>([\s\S]*?)<\/title>/i);
  const title = cleanText(titleMatch ? titleMatch[1] : '');

  // 先頭の見出しを本文から除去（ネイティブ/モーダル上バーに出すため）
  if (source === 'weathernews') {
    body = body.replace(/<h1[^>]*>[\s\S]*?<\/h1>/i, '');
  } else if (kind === 'forecaster' || kind === 'column') {
    body = body.replace(/<h2[^>]*>[\s\S]*?<\/h2>/i, '');
  }

  // tenki コラムの YouTube プレースホルダー (<div id="player_N"></div>) を埋め込みへ置換
  if (ytIds.length) {
    body = body.replace(/<div[^>]*\bid=["']player_(\d+)["'][^>]*>\s*<\/div>/gi, (full, numStr) => {
      const idx = Number(numStr) - 1;
      const vid = ytIds[idx];
      if (!vid || !/^[A-Za-z0-9_-]{6,20}$/.test(vid)) return '';
      return `<iframe src="https://www.youtube-nocookie.com/embed/${vid}" width="100%" height="220" frameborder="0" allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share" allowfullscreen></iframe>`;
    });
  }

  // タグごと削除
  body = body
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/<script[\s\S]*?<\/script>/gi, '')
    .replace(/<style[\s\S]*?<\/style>/gi, '')
    .replace(/<noscript[\s\S]*?<\/noscript>/gi, '')
    .replace(/<link\b[^>]*>/gi, '')
    .replace(/<svg[\s\S]*?<\/svg>/gi, '')
    .replace(/<form[\s\S]*?<\/form>/gi, '')
    .replace(/<button[\s\S]*?<\/button>/gi, '')
    .replace(/<(?:input|select|textarea)\b[^>]*>(?:[\s\S]*?<\/(?:select|textarea)>)?/gi, '');

  // 広告 iframe を削除、動画埋め込み iframe は残して nocookie 化＋allowfullscreen
  body = body.replace(/<iframe\b([^>]*)>([\s\S]*?)<\/iframe>/gi, (full, attrs, inner) => {
    const srcMatch = attrs.match(/\bsrc=["']([^"']+)["']/i);
    const src = srcMatch ? srcMatch[1] : '';
    if (!src) return '';
    const lower = src.toLowerCase();
    if (lower.includes('googletagmanager') || lower.includes('doubleclick') || /(^|[/?._-])ads?([/?._-]|$)/.test(lower)) {
      return '';
    }
    const isMedia = lower.includes('youtube.com') || lower.includes('youtube-nocookie.com') || lower.includes('vimeo.com') || lower.includes('twitter.com') || lower.includes('x.com');
    if (!isMedia) return '';
    let nextAttrs = attrs.replace(/youtube\.com\/embed\//gi, 'youtube-nocookie.com/embed/');
    if (!/\ballowfullscreen\b/i.test(nextAttrs)) nextAttrs += ' allowfullscreen';
    return `<iframe${nextAttrs}>${inner}</iframe>`;
  });

  // <video> に controls playsinline を付与
  body = body.replace(/<video\b([^>]*)>/gi, (full, attrs) => {
    let next = attrs;
    if (!/\bcontrols\b/i.test(next)) next += ' controls';
    if (!/\bplaysinline\b/i.test(next)) next += ' playsinline';
    return `<video${next}>`;
  });

  // <a href="..."><img ...></a> のリンクを外して <img> だけにする
  body = body.replace(/<a\b[^>]*>\s*(<img\b[^>]*>)\s*<\/a>/gi, '$1');

  // <img> の lazy / data-src / srcset 整形
  body = body.replace(/<img\b([^>]*)>/gi, (full, attrs) => {
    let next = attrs;
    const dataSrc = next.match(/\b(?:data-src|data-original)=["']([^"']+)["']/i);
    const dataSrcset = next.match(/\bdata-srcset=["']([^"']+)["']/i);
    if (dataSrc && dataSrc[1]) {
      if (/\bsrc=["'][^"']*["']/i.test(next)) {
        next = next.replace(/\bsrc=["'][^"']*["']/i, `src="${escapeAttr(dataSrc[1])}"`);
      } else {
        next += ` src="${escapeAttr(dataSrc[1])}"`;
      }
    }
    if (dataSrcset && dataSrcset[1] && !/\bsrcset=/i.test(next)) {
      next += ` srcset="${escapeAttr(dataSrcset[1])}"`;
    }
    const hasSrc = /\bsrc=["']([^"']+)["']/i.exec(next);
    if ((!hasSrc || !hasSrc[1] || hasSrc[1].startsWith('data:')) && /\bsrcset=["']([^"']+)["']/i.test(next)) {
      const ss = /\bsrcset=["']([^"']+)["']/i.exec(next)[1];
      const firstUrl = ss.split(',')[0].trim().split(/\s+/)[0];
      if (firstUrl) {
        if (hasSrc) next = next.replace(/\bsrc=["'][^"']*["']/i, `src="${escapeAttr(firstUrl)}"`);
        else next += ` src="${escapeAttr(firstUrl)}"`;
      }
    }
    if (!/\bloading=/i.test(next)) next += ' loading="lazy"';
    if (!/\bdecoding=/i.test(next)) next += ' decoding="async"';
    return `<img${next}>`;
  });

  const html = `<!doctype html>
<html lang="ja">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <base href="${escapeAttr(baseUrl)}">
  <style>
    :root { color-scheme: light dark; }
    body {
      margin: 0; padding: 16px 16px 40px;
      font-family: -apple-system, BlinkMacSystemFont, "Hiragino Sans",
                   "Noto Sans JP", "Yu Gothic", sans-serif;
      font-size: 16px; line-height: 1.9;
      color: #1a1a1a; background: #fff;
      word-break: break-word; overflow-wrap: anywhere;
    }
    h1 { font-size: 22px; line-height: 1.45; margin: 0 0 8px; }
    h2 { font-size: 19px; line-height: 1.5; margin: 28px 0 8px; }
    h3 { font-size: 17px; line-height: 1.5; margin: 22px 0 6px; }
    p { margin: 0 0 14px; }
    a { color: #0b74d1; }
    img { max-width: 100%; height: auto; border-radius: 8px; }
    figure { margin: 16px 0; }
    figcaption { font-size: 12px; opacity: .7; }
    video, iframe { max-width: 100%; }
    iframe { width: 100%; aspect-ratio: 16 / 9; height: auto; border: 0; }
    table { width: 100%; border-collapse: collapse; }
    th, td { border: 1px solid #ddd; padding: 6px; }
    blockquote { margin: 16px 0; padding: 8px 14px; border-left: 3px solid #ccc; }
    ${AD_HIDE_CSS}
    @media (prefers-color-scheme: dark) {
      body { color: #e8e8e8; background: #121212; }
      a { color: #6cb6ff; }
      th, td { border-color: #444; }
      blockquote { border-left-color: #555; }
    }
  </style>
</head>
<body>
${body}
</body>
</html>`;

  return { title, source, baseUrl, html };
}

async function fetchArticle(rawUrl) {
  const { url, source, kind } = validateAndClassify(rawUrl);
  const hit = cache.get(url);
  if (hit && Date.now() - hit.at < TTL_MS) {
    return hit.data;
  }
  const res = await fetch(url, {
    headers: { 'User-Agent': UA, 'Accept-Language': 'ja,en;q=0.9' },
    redirect: 'follow',
    signal: AbortSignal.timeout(15000),
  });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const rawHtml = await res.text();
  const data = cleanArticleHtml(rawHtml, url, source, kind);
  cache.set(url, { at: Date.now(), data });
  return data;
}

module.exports = { fetchArticle, cleanArticleHtml };
