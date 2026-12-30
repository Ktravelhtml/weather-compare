// 天気比較 フロントエンド。外部データは必ず textContent で挿入する。
(() => {
  'use strict';

  const ORDER = ['weathernews', 'yahoo', 'tenki'];
  const NEWS_ORDER = ['weathernews', 'tenki'];
  const NEWS_FILTERS = [
    { key: 'all', label: 'すべて' },
    { key: 'weathernews', label: 'ウェザーニュース' },
    { key: 'tenki', label: 'tenki.jp' },
  ];
  const NEWS_KIND_LABEL = { news: 'ニュース', forecaster: '解説', column: 'コラム' };
  const AUTO_REFRESH_MS = 10 * 60 * 1000;
  const NEWS_REFRESH_MS = 10 * 60 * 1000;
  const STORAGE_KEY = 'weather-compare:city';

  const $ = (id) => document.getElementById(id);
  const els = {
    city: $('city'),
    cityLabel: document.querySelector('.city-label'),
    refresh: $('refresh'),
    loading: $('loading'),
    fetchedAt: $('fetched-at'),
    cached: $('cached'),
    summary: $('summary'),
    columns: $('columns'),
    gError: $('global-error'),
    gErrorText: $('global-error-text'),
    gRetry: $('global-retry'),
    tabWeather: $('tab-weather'),
    tabNews: $('tab-news'),
    tabs: Array.from(document.querySelectorAll('.tab[data-tab]')),
    newsFilters: $('news-filters'),
    newsErrors: $('news-errors'),
    newsList: $('news-list'),
    newsFetchedAt: $('news-fetched-at'),
    articleModal: $('article-modal'),
    articleSource: $('article-source'),
    articleTitle: $('article-title'),
    articleOriginal: $('article-original'),
    articleClose: $('article-close'),
    articleLoading: $('article-loading'),
    articleError: $('article-error'),
    articleFrame: $('article-frame'),
  };

  let activeTab = 'weather';
  let newsFilter = 'all';
  let lastNewsData = null;
  let busy = false;
  let newsBusy = false;
  let lastData = null;
  let lastLoadAt = 0;
  let lastNewsLoadAt = 0;
  let reqSeq = 0;
  let articleReqSeq = 0;

  /* ---------- DOM helper ---------- */
  function h(tag, props, ...children) {
    const el = document.createElement(tag);
    if (props) {
      for (const [k, v] of Object.entries(props)) {
        if (v === null || v === undefined || v === false) continue;
        if (k === 'class') el.className = v;
        else if (k === 'text') el.textContent = v;
        else if (k === 'style') Object.assign(el.style, v);
        else if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
        else el.setAttribute(k, v === true ? '' : v);
      }
    }
    for (const c of children.flat()) {
      if (c === null || c === undefined || c === false) continue;
      el.append(c instanceof Node ? c : document.createTextNode(String(c)));
    }
    return el;
  }

  const isNum = (v) => typeof v === 'number' && Number.isFinite(v);
  const tempText = (v) => (isNum(v) ? `${v}℃` : '—');

  const timeFmt = new Intl.DateTimeFormat('ja-JP', {
    timeZone: 'Asia/Tokyo', hour: '2-digit', minute: '2-digit', hour12: false,
  });
  const newsDateFmt = new Intl.DateTimeFormat('ja-JP', {
    timeZone: 'Asia/Tokyo', month: 'numeric', day: 'numeric',
  });
  const newsDateTimeFmt = new Intl.DateTimeFormat('ja-JP', {
    timeZone: 'Asia/Tokyo', month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false,
  });

  function formatNewsDate(item) {
    if (!item || !item.date) return '—';
    const d = new Date(item.date);
    if (Number.isNaN(d.getTime())) return '—';
    return item.kind === 'column' ? newsDateFmt.format(d) : newsDateTimeFmt.format(d);
  }

  function renderNewsFilters() {
    els.newsFilters.replaceChildren(...NEWS_FILTERS.map((f) =>
      h('button', {
        type: 'button',
        class: `filter-chip${newsFilter === f.key ? ' is-active' : ''}`,
        text: f.label,
        onclick: () => {
          newsFilter = f.key;
          renderNewsFilters();
          if (lastNewsData) renderNews(lastNewsData);
        },
      })
    ));
  }

  function renderNewsRow(item) {
    const kindKey = NEWS_KIND_LABEL[item.kind] ? item.kind : 'news';
    const srcLabel = item.source === 'weathernews' ? 'ウェザーニュース' : 'tenki.jp';
    const accent = item.source === 'weathernews' ? '#00a0e9' : '#f39800';
    const row = h('article', {
      class: 'news-card',
      tabindex: '0',
      role: 'button',
      onclick: () => openArticle(item),
      onkeydown: (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); openArticle(item); } },
    });
    row.style.setProperty('--accent', accent);

    const meta = h('div', { class: 'news-item-meta' },
      h('span', { class: 'news-src-label' }, h('span', { class: 'src-dot', 'aria-hidden': 'true' }), srcLabel),
      h('span', { class: `news-badge news-badge-${kindKey}`, text: NEWS_KIND_LABEL[kindKey] }),
      h('span', { class: 'news-date', text: formatNewsDate(item) }),
    );
    const bodyCol = h('div', { class: 'news-card-body' },
      meta,
      h('h3', { class: 'news-card-title', text: item.title || '' }),
      item.category ? h('div', { class: 'news-cat', text: item.category }) : null,
    );
    row.append(bodyCol);
    if (item.image && /^https?:\/\//.test(item.image)) {
      row.append(h('img', { class: 'news-thumb', src: item.image, alt: '', loading: 'lazy', decoding: 'async' }));
    }
    return row;
  }

  function renderNews(data) {
    lastNewsData = data;
    els.newsFetchedAt.textContent = data && data.fetchedAt
      ? `最終取得 ${timeFmt.format(new Date(data.fetchedAt))}` : '';
    const raw = (data && data.sources) || {};
    const byKey = Array.isArray(raw)
      ? Object.fromEntries(raw.map((s) => [s.key, s]))
      : raw;

    // 失敗ソースのバナー
    const failed = NEWS_ORDER.map((k) => byKey[k]).filter((s) => s && !s.ok);
    els.newsErrors.replaceChildren(...failed.map((s) =>
      h('div', { class: 'err', role: 'status' },
        `${s.label || s.key}: 取得できませんでした（${s.error || '不明なエラー'}）`,
        h('button', { type: 'button', class: 'link-btn', text: '再試行', onclick: () => loadNews() }),
      )
    ));

    // 全ソースを混ぜて日付降順に並べる
    const merged = [];
    for (const k of NEWS_ORDER) {
      const s = byKey[k];
      if (!s || !s.ok || !Array.isArray(s.items)) continue;
      if (newsFilter !== 'all' && k !== newsFilter) continue;
      for (const it of s.items) merged.push(it);
    }
    merged.sort((a, b) => String(b.date || '').localeCompare(String(a.date || '')));

    if (!merged.length) {
      els.newsList.replaceChildren(h('div', { class: 'news-empty', text: '表示できる記事がありません' }));
      return;
    }
    els.newsList.replaceChildren(...merged.map(renderNewsRow));
  }

  async function loadNews() {
    if (newsBusy) return;
    newsBusy = true;
    lastNewsLoadAt = Date.now();
    if (!lastNewsData) {
      els.newsList.replaceChildren(h('div', { class: 'news-empty', text: '読み込み中…' }));
    }
    try {
      const res = await fetch('./api/news', { cache: 'no-store' });
      let body = null;
      try { body = await res.json(); } catch { /* noop */ }
      if (!res.ok) throw new Error((body && body.error) || `HTTP ${res.status}`);
      renderNews(body);
    } catch (e) {
      els.newsErrors.replaceChildren(
        h('div', { class: 'err', role: 'status' },
          `気象ニュースを取得できませんでした（${e.message || e}）`,
          h('button', { type: 'button', class: 'link-btn', text: '再試行', onclick: () => loadNews() }),
        )
      );
      if (!lastNewsData) els.newsList.replaceChildren();
    } finally {
      newsBusy = false;
    }
  }

  /* ---------- 記事リーダーモーダル ---------- */
  function closeArticle() {
    els.articleModal.hidden = true;
    els.articleFrame.srcdoc = '';
    els.articleError.hidden = true;
    document.body.style.overflow = '';
  }

  async function openArticle(item) {
    const seq = ++articleReqSeq;
    const srcLabel = item.source === 'weathernews' ? 'ウェザーニュース' : 'tenki.jp';
    els.articleSource.textContent = srcLabel;
    els.articleTitle.textContent = item.title || '';
    els.articleOriginal.href = item.url || '#';
    els.articleError.hidden = true;
    els.articleLoading.hidden = false;
    els.articleFrame.hidden = true;
    els.articleFrame.srcdoc = '';
    els.articleModal.hidden = false;
    document.body.style.overflow = 'hidden';

    try {
      const res = await fetch(`./api/article?url=${encodeURIComponent(item.url)}`, { cache: 'no-store' });
      let body = null;
      try { body = await res.json(); } catch { /* noop */ }
      if (!res.ok) throw new Error((body && body.error) || `HTTP ${res.status}`);
      if (seq !== articleReqSeq) return;
      if (body.title) els.articleTitle.textContent = body.title;
      els.articleFrame.hidden = false;
      els.articleFrame.srcdoc = body.html || '';
      els.articleLoading.hidden = true;
    } catch (e) {
      if (seq !== articleReqSeq) return;
      els.articleLoading.hidden = true;
      els.articleFrame.hidden = true;
      els.articleError.hidden = false;
      els.articleError.replaceChildren(
        h('div', { class: 'err', role: 'status' },
          `記事を読み込めませんでした（${e.message || e}）`,
          h('button', { type: 'button', class: 'link-btn', text: '再試行', onclick: () => openArticle(item) }),
          ' ',
          h('a', { href: item.url, target: '_blank', rel: 'noopener noreferrer', text: '元記事を開く ↗' }),
        )
      );
    }
  }

  function selectTab(next) {
    activeTab = next;
    els.tabs.forEach((btn) => {
      const on = btn.dataset.tab === next;
      btn.classList.toggle('is-active', on);
      btn.setAttribute('aria-selected', on ? 'true' : 'false');
    });
    const isNews = next === 'news';
    els.tabWeather.hidden = isNews;
    els.tabNews.hidden = !isNews;
    if (els.cityLabel) els.cityLabel.hidden = isNews;
    els.summary.hidden = isNews || !els.summary.childNodes.length;
    if (isNews && (!lastNewsData || Date.now() - lastNewsLoadAt >= NEWS_REFRESH_MS)) {
      loadNews();
    }
  }

  /* ---------- 描画 ---------- */
  function renderSummary(summary) {
    const s = els.summary;
    s.replaceChildren();
    const parts = [];
    if (summary && summary.high) parts.push(rangePart('今日の最高', summary.high, true));
    if (summary && summary.low) parts.push(rangePart(parts.length ? '最低' : '今日の最低', summary.low, false));
    if (!parts.length) { s.hidden = true; return; }
    parts.forEach((p, i) => {
      if (i) s.append(h('span', { class: 'sep', 'aria-hidden': 'true', text: '/' }));
      s.append(p);
    });
    s.hidden = false;
  }

  function rangePart(label, r, showSpread) {
    const warn = r.spread >= 3;
    const range = r.min === r.max ? `${r.min}℃` : `${r.min}〜${r.max}℃`;
    const span = h('span', null, `${label} `, h('strong', { text: range }));
    if (showSpread || warn) {
      span.append(' ', h('span', {
        class: warn ? 'warn' : null,
        title: warn ? 'サイト間で予報が3℃以上割れています' : null,
        text: `（ばらつき ${r.spread}℃${warn ? ' ⚠' : ''}）`,
      }));
    }
    return span;
  }

  function renderCurrent(cur) {
    if (!cur || !isNum(cur.temp)) {
      return [h('div', { class: 'current none', text: '現在値なし' })];
    }
    const out = [h('div', { class: 'current' },
      h('span', { class: 'temp', text: `${cur.temp}℃` }),
      cur.weather ? h('span', { class: 'wx', text: cur.weather }) : null,
    )];
    const sub = [];
    if (isNum(cur.humidity)) sub.push(`湿度 ${cur.humidity}%`);
    if (isNum(cur.pressure)) sub.push(`気圧 ${cur.pressure}hPa`);
    if (isNum(cur.wind)) sub.push(`風 ${cur.wind}m/s`);
    if (sub.length) out.push(h('div', { class: 'current-sub' }, sub.map((t) => h('span', { text: t }))));
    return out;
  }

  function renderPrecip(day) {
    const vals = Array.isArray(day.precip) ? day.precip : [];
    if (!vals.length) return null;
    const labels = Array.isArray(day.precipLabels) ? day.precipLabels : [];
    const list = h('ul', { class: 'precip', 'aria-label': '降水確率' });
    vals.forEach((v, i) => {
      const has = isNum(v);
      const pct = has ? Math.max(0, Math.min(100, v)) : 0;
      list.append(h('li', { class: has ? null : 'null' },
        h('span', { class: 'plabel', text: labels[i] || `#${i + 1}` }),
        h('span', { class: 'track', 'aria-hidden': 'true' },
          h('span', { class: 'fill', style: { width: `${pct}%` } })),
        h('span', { class: 'pval', text: has ? `${v}%` : '—' }),
      ));
    });
    return h('div', null, h('div', { class: 'precip-title', text: '降水確率' }), list);
  }

  function renderDay(day) {
    const extra = [];
    if (day.wind) extra.push(`風: ${day.wind}`);
    if (day.wave) extra.push(`波: ${day.wave}`);
    return h('article', { class: 'day' },
      h('div', { class: 'day-head' },
        h('span', { class: 'day-label', text: day.label || '' }),
        day.date ? h('span', { class: 'day-date', text: day.date }) : null,
      ),
      h('div', { class: 'day-main' },
        h('span', { class: 'emoji', 'aria-hidden': 'true', text: day.emoji || '' }),
        h('span', { class: 'day-wx', text: day.weather || '—' }),
        h('span', { class: 'temps', 'aria-label': `最高 ${tempText(day.high)} 最低 ${tempText(day.low)}` },
          h('span', { class: 'hi', text: tempText(day.high) }),
          h('span', { class: 'slash', text: '/' }),
          h('span', { class: 'lo', text: tempText(day.low) }),
        ),
      ),
      renderPrecip(day),
      extra.length ? h('div', { class: 'day-extra', text: extra.join('　') }) : null,
    );
  }

  function renderColumn(src, key) {
    if (!src) {
      src = { key, name: key, color: '#888', ok: false, error: 'データがありません', days: [] };
    }
    const col = h('section', { class: 'col', 'aria-label': src.name || key });
    if (/^#[0-9a-f]{3,8}$/i.test(src.color || '')) col.style.setProperty('--accent', src.color);

    col.append(h('div', null,
      h('h2', { class: 'src-name' }, h('span', { class: 'src-dot', 'aria-hidden': 'true' }), src.name || key),
      src.location ? h('p', { class: 'location', text: src.location }) : null,
    ));

    if (!src.ok) {
      col.append(h('div', { class: 'err', role: 'status' },
        `取得できませんでした（${src.error || '不明なエラー'}）`,
        h('button', { type: 'button', class: 'link-btn', text: '再試行', onclick: () => load() }),
      ));
    } else {
      col.append(...renderCurrent(src.current));
      const days = Array.isArray(src.days) ? src.days.slice(0, 2) : [];
      if (days.length) days.forEach((d) => col.append(renderDay(d)));
      else col.append(h('div', { class: 'current none', text: '予報データなし' }));
    }

    if (src.url && /^https?:\/\//.test(src.url)) {
      col.append(h('div', { class: 'col-foot' },
        h('a', { href: src.url, target: '_blank', rel: 'noopener noreferrer', text: '元のページを開く ↗' })));
    }
    return col;
  }

  function render(data) {
    lastData = data;
    els.fetchedAt.textContent = data.fetchedAt ? `最終取得 ${timeFmt.format(new Date(data.fetchedAt))}` : '';
    els.cached.hidden = data.cached !== true;
    renderSummary(data.summary);
    const sources = data.sources || {};
    els.columns.replaceChildren(...ORDER.map((k) => renderColumn(sources[k], k)));
    if (data.city && data.city.id && els.city.value !== data.city.id) els.city.value = data.city.id;
  }

  /* ---------- 状態 ---------- */
  function setBusy(on) {
    busy = on;
    els.refresh.disabled = on;
    els.gRetry.disabled = on;
    els.loading.hidden = !on;
    els.columns.setAttribute('aria-busy', on ? 'true' : 'false');
    els.columns.classList.toggle('is-loading', on && !!lastData);
  }

  function showGlobalError(msg) {
    els.gErrorText.textContent = msg;
    els.gError.hidden = false;
    if (!lastData) els.columns.replaceChildren(); // スケルトンを消す
  }

  async function load() {
    if (busy) return;
    const city = els.city.value || 'tokyo';
    const seq = ++reqSeq;
    lastLoadAt = Date.now(); // 失敗時も10分は自動再試行しない
    setBusy(true);
    try {
      const res = await fetch(`./api/weather?city=${encodeURIComponent(city)}`, { cache: 'no-store' });
      let body = null;
      try { body = await res.json(); } catch { /* noop */ }
      if (!res.ok) throw new Error((body && body.error) || `HTTP ${res.status}`);
      if (seq !== reqSeq) return;
      els.gError.hidden = true;
      render(body);
    } catch (e) {
      if (seq !== reqSeq) return;
      showGlobalError(`天気データを取得できませんでした（${e.message || e}）`);
    } finally {
      if (seq === reqSeq) setBusy(false);
    }
  }

  async function loadCities() {
    try {
      const res = await fetch('./api/cities');
      const { cities } = await res.json();
      const saved = localStorage.getItem(STORAGE_KEY);
      const initial = cities.some((c) => c.id === saved) ? saved : 'tokyo';
      els.city.replaceChildren(...cities.map((c) =>
        h('option', { value: c.id, text: c.name, selected: c.id === initial })));
      els.city.value = initial;
    } catch {
      els.city.replaceChildren(h('option', { value: 'tokyo', text: '東京' }));
    }
  }

  /* ---------- イベント ---------- */
  els.tabs.forEach((btn) => btn.addEventListener('click', () => selectTab(btn.dataset.tab)));
  els.refresh.addEventListener('click', () => {
    if (activeTab === 'news') loadNews();
    else load();
  });
  els.gRetry.addEventListener('click', () => load());
  els.city.addEventListener('change', () => {
    try { localStorage.setItem(STORAGE_KEY, els.city.value); } catch { /* noop */ }
    busy = false; // 都市切替は実行中でも新しいリクエストを優先（ニュースは触らない）
    load();
  });
  els.articleClose.addEventListener('click', closeArticle);
  els.articleModal.addEventListener('click', (e) => {
    if (e.target === els.articleModal) closeArticle();
  });
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && !els.articleModal.hidden) closeArticle();
  });

  // 10分ごとに自動更新（表示中タブのみ）
  setInterval(() => {
    if (document.visibilityState !== 'visible') return;
    if (activeTab === 'weather' && lastLoadAt && Date.now() - lastLoadAt >= AUTO_REFRESH_MS - 1000) load();
    if (activeTab === 'news' && lastNewsLoadAt && Date.now() - lastNewsLoadAt >= NEWS_REFRESH_MS - 1000) loadNews();
  }, 30 * 1000);
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState !== 'visible') return;
    if (activeTab === 'weather' && lastLoadAt && Date.now() - lastLoadAt >= AUTO_REFRESH_MS) load();
    if (activeTab === 'news' && lastNewsLoadAt && Date.now() - lastNewsLoadAt >= NEWS_REFRESH_MS) loadNews();
  });

  renderNewsFilters();
  loadCities().then(load);
})();
