// 動作確認用: node scripts/fetch-sample.js [cityId]
const { fetchAll } = require('../lib/scrapers');
const { CITIES } = require('../lib/cities');

(async () => {
  const arg = process.argv[2];
  const targets = arg ? [arg] : CITIES.map((c) => c.id);
  for (const id of targets) {
    const data = await fetchAll(id, { force: true });
    console.log(`\n### ${data.city.name} (${id})  ${data.fetchedAt}`);
    for (const key of ['weathernews', 'yahoo', 'tenki']) {
      const s = data.sources[key];
      if (!s || !s.ok) {
        console.log(`- ${key}: NG ${s ? s.error : 'missing'}`);
        continue;
      }
      const cur = s.current ? `${s.current.temp}℃ ${s.current.weather || ''}` : '現在値なし';
      console.log(`- ${key}: OK ${s.location} / 現在: ${cur}`);
      for (const d of s.days) {
        console.log(`    ${d.label} ${d.date} ${d.emoji} ${d.weather} ${d.high}/${d.low} 降水[${d.precip.join(',')}]`);
      }
    }
  }
})();
