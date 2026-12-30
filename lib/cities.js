// 都市ごとの各サイトの地点コード。
// tenki.jp  : /forecast/{tenki}/   （エリアコード）
// Yahoo!天気 : /weather/jp/{yahoo}.html （一部は /weather/jp/{yahoo}/）
// Weathernews: /onebox/{lat}/{lon}/
const CITIES = [
  { id: 'amagasaki', name: '尼崎',   tenki: '6/31/6310/28202',  yahoo: '28/6310', lat: 34.7336, lon: 135.4064 },
  { id: 'sapporo',   name: '札幌',   tenki: '1/2/1400/1100',   yahoo: '1b/1400', lat: 43.0618, lon: 141.3545 },
  { id: 'sendai',    name: '仙台',   tenki: '2/7/3410/4100',    yahoo: '4/3410',  lat: 38.2682, lon: 140.8694 },
  { id: 'tokyo',     name: '東京',   tenki: '3/16/4410/13101',  yahoo: '13/4410', lat: 35.6895, lon: 139.6917 },
  { id: 'yokohama',  name: '横浜',   tenki: '3/17/4610/14100',  yahoo: '14/4610', lat: 35.4437, lon: 139.6380 },
  { id: 'nagoya',    name: '名古屋', tenki: '5/26/5110/23100',  yahoo: '23/5110', lat: 35.1815, lon: 136.9066 },
  { id: 'kyoto',     name: '京都',   tenki: '6/29/6110/26100',  yahoo: '26/6110', lat: 35.0116, lon: 135.7681 },
  { id: 'osaka',     name: '大阪',   tenki: '6/30/6200/27100',  yahoo: '27/6200', lat: 34.6937, lon: 135.5023 },
  { id: 'kobe',      name: '神戸',   tenki: '6/31/6310/28100',  yahoo: '28/6310', lat: 34.6901, lon: 135.1955 },
  { id: 'hiroshima', name: '広島',   tenki: '7/37/6710/34100',  yahoo: '34/6710', lat: 34.3853, lon: 132.4553 },
  { id: 'fukuoka',   name: '福岡',   tenki: '9/43/8210/40130',  yahoo: '40/8210', lat: 33.5904, lon: 130.4017 },
];

const SOURCES = {
  weathernews: {
    name: 'ウェザーニュース',
    color: '#00a0e9',
    url: (c) => `https://weathernews.jp/onebox/${c.lat}/${c.lon}/`,
  },
  yahoo: {
    name: 'Yahoo!天気',
    color: '#ff0033',
    // 北海道の一部は 1b/1400 のような英字混じりコード
    url: (c) =>
      c.yahoo.includes('/')
        ? `https://weather.yahoo.co.jp/weather/jp/${c.yahoo}.html`
        : `https://weather.yahoo.co.jp/weather/jp/${c.yahoo}/`,
  },
  tenki: {
    name: 'tenki.jp',
    color: '#f39800',
    url: (c) => `https://tenki.jp/forecast/${c.tenki}/`,
  },
};

function getCity(id) {
  return CITIES.find((c) => c.id === id) || CITIES.find((c) => c.id === 'tokyo');
}

module.exports = { CITIES, SOURCES, getCity };
