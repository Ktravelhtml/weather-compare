import XCTest
@testable import SoraKurabe

final class ParserAndLogicTests: XCTestCase {
    func testWeatherClassifier() {
        let a = WeatherClassifier.classify("晴のち時々雨")
        XCTAssertEqual(a?.main, .sun)
        XCTAssertEqual(a?.sub, .rain)
        XCTAssertEqual(a?.join, .later)

        let b = WeatherClassifier.classify("曇り一時雨")
        XCTAssertEqual(b?.main, .cloud)
        XCTAssertEqual(b?.sub, .rain)
        XCTAssertEqual(b?.join, .sometimes)

        let c = WeatherClassifier.classify("大雨・嵐")
        XCTAssertEqual(c?.main, .heavyRain)
        XCTAssertEqual(c?.join, WxJoin.none)
    }

    func testUmbrellaConsensus() {
        let base = SimpleDate(year: 2026, month: 6, day: 10).atStartOfDay().addingHours(9)
        let wetPoints = [
            HourPoint(time: base, weather: "くもり", temp: 22, rainMm: 0.0, pop: 20),
            HourPoint(time: base.addingHours(2), weather: "雨", temp: 20, rainMm: 2.0, pop: 70),
        ]
        let dryPoints = [
            HourPoint(time: base, weather: "晴れ", temp: 24, rainMm: 0.0, pop: 10),
        ]
        let v1 = UmbrellaLogic.judge(points: wetPoints, now: base)!
        let v2 = UmbrellaLogic.judge(points: dryPoints, now: base)!
        XCTAssertEqual(v1.level, .need)
        XCTAssertEqual(v2.level, .none)
        // 同数なら慎重な方（need）を採る
        XCTAssertEqual(UmbrellaLogic.consensus([v1, v2]), .need)
    }

    func testLaundrySimulation() {
        let date = SimpleDate(year: 2026, month: 5, day: 15)
        let start = date.atStartOfDay().addingHours(9)
        let points = (0..<12).map { h in
            HourPoint(time: start.addingHours(h), weather: "晴れ", temp: 24.0, rainMm: 0.0, pop: 0, humidity: 40)
        }
        let result = LaundryLogic.simulate(
            points: points,
            start: start,
            sunOf: { SunCalculator.times(date: $0, lat: 35.6895, lon: 139.6917) },
            kind: .normal
        )
        if case .dry(let at, _) = result {
            XCTAssertTrue(at > start)
        } else {
            XCTFail("Expected dry result, got \(String(describing: result))")
        }
    }

    func testSunCalculatorTokyo() {
        let date = SimpleDate(year: 2026, month: 6, day: 21)
        let sun = SunCalculator.times(date: date, lat: 35.6895, lon: 139.6917)
        XCTAssertNotNil(sun.rise)
        XCTAssertNotNil(sun.set)
        if let rise = sun.rise, let set = sun.set {
            XCTAssertTrue((4...5).contains(rise.hour))
            XCTAssertTrue((18...19).contains(set.hour))
        }
    }

    func testResolveMonthDayAcrossYearBoundary() {
        let dec = SimpleDate(year: 2026, month: 12, day: 30)
        let jan = resolveMonthDay(month: 1, day: 2, today: dec)
        XCTAssertEqual(jan, SimpleDate(year: 2027, month: 1, day: 2))
    }

    func testNowcastParseTimes() {
        let n1 = #"[{"basetime":"20260610000000","validtime":"20260610000000"}]"#
        let n2 = #"[{"basetime":"20260610000000","validtime":"20260610000500"}]"#
        let (frames, nowIdx) = NowcastRepository.buildFrames(n1: n1, n2: n2)
        XCTAssertEqual(frames.count, 2)
        XCTAssertEqual(nowIdx, 0)
        XCTAssertFalse(frames[0].isForecast)
        XCTAssertTrue(frames[1].isForecast)
    }

    func testNewsParserWeathernewsAndTenkiColumn() throws {
        let wnHtml = """
        <a href="/news/202612/100231/" class="card">
          <p data-text="title">12月11日(金) 各地の気温変化と最適な服装 NEW!</p>
          <p data-text="date">2026.12.10 16:31</p>
          <p data-tag="weather">気象</p>
        </a>
        <a href="/news/202612/100231/" class="dup">
          <p data-text="title">重複</p>
        </a>
        """
        let wn = try NewsParser.weathernews(wnHtml)
        XCTAssertEqual(wn.count, 1)
        XCTAssertEqual(wn[0].title, "12月11日(金) 各地の気温変化と最適な服装")
        XCTAssertEqual(wn[0].url, "https://weathernews.jp/news/202612/100231/")
        XCTAssertEqual(wn[0].category, "気象")
        XCTAssertEqual(newsDateText(wn[0]), "12/10 16:31")

        let tkHtml = """
        <ul class="suppl-entries-list">
          <li>
            <a href="/mountain/column/123.html">
              <p class="title">知っておきたい雲の種類 NEW</p>
              <span class="date-time">2026/12/10</span>
            </a>
          </li>
        </ul>
        """
        let tk = try NewsParser.tenkiList(tkHtml, marker: "suppl-entries-list", kind: .column)
        XCTAssertEqual(tk.count, 1)
        XCTAssertEqual(tk[0].title, "知っておきたい雲の種類")
        XCTAssertEqual(tk[0].url, "https://tenki.jp/mountain/column/123.html")
        XCTAssertNil(tk[0].category)
        XCTAssertEqual(newsDateText(tk[0]), "12/10")
    }
}
