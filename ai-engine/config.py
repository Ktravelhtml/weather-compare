# 11対象都市の定義（先行検証: 尼崎 + 既存10都市）
# station_id: 気象庁アメダス公式観測所コード（amedastable.json で実測検証済み）
# prec_no / block_no: 気象庁 過去データ検索 (daily_s1.php) の最寄り気象台コード（初日ブートストラップ用）
#   ※ 答え合わせ本体は常に station_id のアメダス公式実測のみ使用（ERA5等の再解析は一切使わない）

CITIES = [
    {
        "id": "amagasaki",
        "name": "尼崎",
        "lat": 34.7336,
        "lon": 135.4064,
        "station_id": "62051",      # 豊中 (6.3km・気温/降水/風/日照)
        "fallback_station": "62078", # 大阪 (気圧/湿度/日照補完)
        "prec_no": "62",
        "block_no": "47772",        # 大阪管区気象台 (v1長期ブートストラップ用)
    },
    {
        "id": "sapporo",
        "name": "札幌",
        "lat": 43.0618,
        "lon": 141.3545,
        "station_id": "14163",
        "fallback_station": None,
        "prec_no": "14",
        "block_no": "47412",
    },
    {
        "id": "sendai",
        "name": "仙台",
        "lat": 38.2682,
        "lon": 140.8694,
        "station_id": "34392",
        "fallback_station": None,
        "prec_no": "34",
        "block_no": "47590",
    },
    {
        "id": "tokyo",
        "name": "東京",
        "lat": 35.6895,
        "lon": 139.6917,
        "station_id": "44132",
        "fallback_station": None,
        "prec_no": "44",
        "block_no": "47662",
    },
    {
        "id": "yokohama",
        "name": "横浜",
        "lat": 35.4437,
        "lon": 139.6380,
        "station_id": "46106",
        "fallback_station": None,
        "prec_no": "46",
        "block_no": "47670",
    },
    {
        "id": "nagoya",
        "name": "名古屋",
        "lat": 35.1815,
        "lon": 136.9066,
        "station_id": "51106",
        "fallback_station": None,
        "prec_no": "51",
        "block_no": "47636",
    },
    {
        "id": "kyoto",
        "name": "京都",
        "lat": 35.0116,
        "lon": 135.7681,
        "station_id": "61286",
        "fallback_station": None,
        "prec_no": "61",
        "block_no": "47759",
    },
    {
        "id": "osaka",
        "name": "大阪",
        "lat": 34.6937,
        "lon": 135.5023,
        "station_id": "62078",
        "fallback_station": None,
        "prec_no": "62",
        "block_no": "47772",
    },
    {
        "id": "kobe",
        "name": "神戸",
        "lat": 34.6901,
        "lon": 135.1955,
        "station_id": "63518",
        "fallback_station": None,
        "prec_no": "63",
        "block_no": "47770",
    },
    {
        "id": "hiroshima",
        "name": "広島",
        "lat": 34.3853,
        "lon": 132.4553,
        "station_id": "67437",
        "fallback_station": None,
        "prec_no": "67",
        "block_no": "47765",
    },
    {
        "id": "fukuoka",
        "name": "福岡",
        "lat": 33.5904,
        "lon": 130.4017,
        "station_id": "82182",
        "fallback_station": None,
        "prec_no": "82",
        "block_no": "47807",
    },
]

CITY_BY_ID = {c["id"]: c for c in CITIES}

DOMESTIC_SOURCES = ["weathernews", "yahoo", "tenki"]
GLOBAL_MODELS = ["jma_seamless", "ecmwf_ifs025", "gfs_seamless", "icon_seamless"]
ALL_SOURCES = DOMESTIC_SOURCES + GLOBAL_MODELS

SOURCE_LABELS = {
    "ai_blend": "SoraKurabe Blend (AI)",
    "weathernews": "ウェザーニュース",
    "yahoo": "Yahoo!天気",
    "tenki": "tenki.jp",
    "jma_seamless": "JMA (気象庁モデル)",
    "ecmwf_ifs025": "ECMWF (欧州モデル)",
    "gfs_seamless": "GFS (米国モデル)",
    "icon_seamless": "ICON (ドイツモデル)",
}

DB_PATH = "/data/sorakurabe_ai.db"
WEATHER_API_BASE = "http://weather-compare:3000"
