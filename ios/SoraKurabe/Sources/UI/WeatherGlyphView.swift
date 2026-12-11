import SwiftUI

/// Android 版 `WeatherIcon.kt` を忠実に SwiftUI Canvas へ移植した天気アイコン。
/// 横長角丸タイル（縦横比 1.36）の色付き背景＋白い図柄で、ライトモード・ダークモード・Liquid Glass 上でもくっきり視認できる。
public struct WeatherGlyphView: View {
    @Environment(\.colorScheme) private var scheme
    public let text: String?
    public var size: CGFloat = 28

    private static let aspect: CGFloat = 1.36

    public init(text: String?, size: CGFloat = 28) {
        self.text = text
        self.size = size
    }

    public var body: some View {
        let icon = WeatherClassifier.classify(text)
        let gapColor: Color = scheme == .dark ? Color.black.opacity(0.65) : Color.white.opacity(0.92)
        let emptyColor: Color = Color.secondary.opacity(0.22)

        Canvas { ctx, canvasSize in
            let w = canvasSize.width
            let h = canvasSize.height
            let corner = h * 0.16
            let tileRect = CGRect(x: 0, y: 0, width: w, height: h)
            let tilePath = Path(roundedRect: tileRect, cornerRadius: corner)

            guard let icon else {
                ctx.fill(tilePath, with: .color(emptyColor))
                return
            }

            ctx.clip(to: tilePath)

            switch icon.join {
            case .none:
                ctx.fill(Path(tileRect), with: .color(tileColor(for: icon.main)))
                drawGlyph(icon.main, center: CGPoint(x: w * 0.5, y: h * 0.5), s: h * 0.92, in: &ctx)

            case .sometimes:
                let sub = icon.sub ?? icon.main
                ctx.fill(Path(tileRect), with: .color(tileColor(for: icon.main)))
                drawGlyph(icon.main, center: CGPoint(x: w * 0.33, y: h * 0.40), s: h * 0.86, in: &ctx)

                var inset = Path()
                inset.move(to: CGPoint(x: w * 0.57, y: h * 0.47))
                inset.addLine(to: CGPoint(x: w * 1.02, y: h * 0.47))
                inset.addLine(to: CGPoint(x: w * 1.02, y: h * 1.02))
                inset.addLine(to: CGPoint(x: w * 0.47, y: h * 1.02))
                inset.closeSubpath()

                ctx.stroke(inset, with: .color(gapColor), style: StrokeStyle(lineWidth: h * 0.07, lineJoin: .round))
                ctx.fill(inset, with: .color(tileColor(for: sub)))
                var subCtx = ctx
                subCtx.clip(to: inset)
                drawGlyph(sub, center: CGPoint(x: w * 0.77, y: h * 0.75), s: h * 0.50, in: &subCtx)

            case .later:
                let sub = icon.sub ?? icon.main
                ctx.fill(Path(tileRect), with: .color(gapColor))

                var left = Path()
                left.move(to: CGPoint(x: 0, y: 0))
                left.addLine(to: CGPoint(x: w * 0.46, y: 0))
                left.addLine(to: CGPoint(x: w * 0.58, y: h * 0.5))
                left.addLine(to: CGPoint(x: w * 0.46, y: h))
                left.addLine(to: CGPoint(x: 0, y: h))
                left.closeSubpath()

                var right = Path()
                right.move(to: CGPoint(x: w * 0.52, y: 0))
                right.addLine(to: CGPoint(x: w, y: 0))
                right.addLine(to: CGPoint(x: w, y: h))
                right.addLine(to: CGPoint(x: w * 0.52, y: h))
                right.addLine(to: CGPoint(x: w * 0.64, y: h * 0.5))
                right.closeSubpath()

                ctx.fill(left, with: .color(tileColor(for: icon.main)))
                ctx.fill(right, with: .color(tileColor(for: sub)))

                var leftCtx = ctx
                leftCtx.clip(to: left)
                drawGlyph(icon.main, center: CGPoint(x: w * 0.25, y: h * 0.5), s: h * 0.66, in: &leftCtx)

                var rightCtx = ctx
                rightCtx.clip(to: right)
                drawGlyph(sub, center: CGPoint(x: w * 0.80, y: h * 0.5), s: h * 0.66, in: &rightCtx)
            }
        }
        .frame(width: size * Self.aspect, height: size)
        .accessibilityLabel(text ?? "天気")
    }

    // MARK: - Tile Colors (Android WeatherIcon.kt と同一配色)

    private func tileColor(for wx: Wx) -> Color {
        let dark = scheme == .dark
        switch wx {
        case .sun: return dark ? Color(red: 1.0, green: 0.60, blue: 0.05) : Color(red: 1.0, green: 0x8A / 255.0, blue: 0.0)
        case .hot: return Color(red: 0xE5 / 255.0, green: 0x31 / 255.0, blue: 0x25 / 255.0)
        case .cloud: return dark ? Color(red: 0x5B / 255.0, green: 0x67 / 255.0, blue: 0x7A / 255.0) : Color(red: 0x92 / 255.0, green: 0x9B / 255.0, blue: 0xA8 / 255.0)
        case .fog: return dark ? Color(red: 0x64 / 255.0, green: 0x74 / 255.0, blue: 0x8B / 255.0) : Color(red: 0xA4 / 255.0, green: 0xAE / 255.0, blue: 0xBA / 255.0)
        case .lightRain: return Color(red: 0x4A / 255.0, green: 0xA3 / 255.0, blue: 1.0)
        case .rain: return Color(red: 0x1E / 255.0, green: 0x88 / 255.0, blue: 0xF0 / 255.0)
        case .heavyRain: return Color(red: 0x1B / 255.0, green: 0x4E / 255.0, blue: 0x9E / 255.0)
        case .sleet: return Color(red: 0x5E / 255.0, green: 0x8F / 255.0, blue: 0xD6 / 255.0)
        case .snow: return dark ? Color(red: 0x5B / 255.0, green: 0x9B / 255.0, blue: 0xD5 / 255.0) : Color(red: 0x7A / 255.0, green: 0xB5 / 255.0, blue: 0xEE / 255.0)
        case .heavySnow: return Color(red: 0x4A / 255.0, green: 0x7F / 255.0, blue: 0xC2 / 255.0)
        case .thunder: return Color(red: 0x55 / 255.0, green: 0x45 / 255.0, blue: 0x9A / 255.0)
        }
    }

    // MARK: - Glyphs (White vector drawings)

    private func drawGlyph(_ wx: Wx, center c: CGPoint, s: CGFloat, in ctx: inout GraphicsContext) {
        switch wx {
        case .sun:
            drawSun(c, s, in: &ctx)
        case .hot:
            drawHotSun(c, s, in: &ctx)
        case .cloud:
            drawCloud(CGPoint(x: c.x, y: c.y + s * 0.04), s, in: &ctx)
        case .fog:
            drawFog(c, s, in: &ctx)
        case .lightRain:
            drawCloud(CGPoint(x: c.x, y: c.y - s * 0.12), s * 0.86, in: &ctx)
            drawDrops(c, s, rows: [[-0.10, 0.12]], in: &ctx)
        case .rain:
            drawCloud(CGPoint(x: c.x, y: c.y - s * 0.14), s * 0.86, in: &ctx)
            drawDrops(c, s, rows: [[-0.20, 0.0, 0.20], [-0.10, 0.10]], in: &ctx)
        case .heavyRain:
            drawCloud(CGPoint(x: c.x, y: c.y - s * 0.16), s * 0.86, in: &ctx)
            drawStreaks(c, s, in: &ctx)
        case .sleet:
            drawCloud(CGPoint(x: c.x, y: c.y - s * 0.14), s * 0.86, in: &ctx)
            drawDrops(c, s, rows: [[-0.16]], in: &ctx)
            drawFlakes(c, s, xs: [0.12], y: 0.20, in: &ctx)
            drawFlakes(c, s, xs: [-0.02], y: 0.33, in: &ctx)
        case .snow:
            drawSnowman(c, s, in: &ctx)
        case .heavySnow:
            drawCloud(CGPoint(x: c.x, y: c.y - s * 0.16), s * 0.86, in: &ctx)
            drawFlakes(c, s, xs: [-0.22, 0.0, 0.22], y: 0.20, in: &ctx)
            drawFlakes(c, s, xs: [-0.11, 0.11], y: 0.33, in: &ctx)
        case .thunder:
            drawCloud(CGPoint(x: c.x, y: c.y - s * 0.14), s * 0.86, in: &ctx)
            drawBolt(c, s, in: &ctx)
        }
    }

    private func fillCircle(_ center: CGPoint, radius r: CGFloat, color: Color = .white, in ctx: inout GraphicsContext) {
        let rect = CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)
        ctx.fill(Path(ellipseIn: rect), with: .color(color))
    }

    private func drawSun(_ c: CGPoint, _ s: CGFloat, in ctx: inout GraphicsContext) {
        let r = s * 0.17
        fillCircle(c, radius: r, in: &ctx)
        let stroke = s * 0.065
        for i in 0..<8 {
            let a = Double(i) * 45.0 * .pi / 180.0
            let r1 = r * 1.55
            let r2 = r * 2.10
            var line = Path()
            line.move(to: CGPoint(x: c.x + CGFloat(cos(a)) * r1, y: c.y + CGFloat(sin(a)) * r1))
            line.addLine(to: CGPoint(x: c.x + CGFloat(cos(a)) * r2, y: c.y + CGFloat(sin(a)) * r2))
            ctx.stroke(line, with: .color(.white), style: StrokeStyle(lineWidth: stroke, lineCap: .round))
        }
    }

    private func drawHotSun(_ c: CGPoint, _ s: CGFloat, in ctx: inout GraphicsContext) {
        let r = s * 0.17
        fillCircle(c, radius: r, in: &ctx)
        let stroke = s * 0.07
        for i in 0..<8 {
            let angle = Angle.degrees(Double(i) * 45.0 + 10.0)
            var rayCtx = ctx
            rayCtx.translateBy(x: c.x, y: c.y)
            rayCtx.rotate(by: angle)
            var p = Path()
            p.move(to: CGPoint(x: r * 1.5, y: -r * 0.25))
            p.addLine(to: CGPoint(x: r * 1.95, y: -r * 0.25))
            p.addLine(to: CGPoint(x: r * 2.15, y: r * 0.20))
            rayCtx.stroke(p, with: .color(.white), style: StrokeStyle(lineWidth: stroke, lineCap: .round, lineJoin: .round))
        }
    }

    private func drawCloud(_ c: CGPoint, _ s: CGFloat, in ctx: inout GraphicsContext) {
        fillCircle(CGPoint(x: c.x + s * 0.03, y: c.y - s * 0.07), radius: s * 0.20, in: &ctx)
        fillCircle(CGPoint(x: c.x - s * 0.19, y: c.y + s * 0.02), radius: s * 0.14, in: &ctx)
        fillCircle(CGPoint(x: c.x + s * 0.24, y: c.y + s * 0.04), radius: s * 0.12, in: &ctx)
        let base = CGRect(x: c.x - s * 0.33, y: c.y, width: s * 0.69, height: s * 0.16)
        ctx.fill(Path(roundedRect: base, cornerRadius: s * 0.08), with: .color(.white))
    }

    private func drawDrops(_ c: CGPoint, _ s: CGFloat, rows: [[CGFloat]], in ctx: inout GraphicsContext) {
        for (rowIdx, xs) in rows.enumerated() {
            let y = c.y + s * (0.17 + CGFloat(rowIdx) * 0.15)
            for dx in xs {
                drawDrop(bottom: CGPoint(x: c.x + s * dx, y: y), r: s * 0.05, in: &ctx)
            }
        }
    }

    private func drawDrop(bottom: CGPoint, r: CGFloat, in ctx: inout GraphicsContext) {
        var p = Path()
        p.move(to: CGPoint(x: bottom.x, y: bottom.y - r * 2.4))
        p.addCurve(
            to: CGPoint(x: bottom.x + r, y: bottom.y),
            control1: CGPoint(x: bottom.x + r * 0.3, y: bottom.y - r * 1.4),
            control2: CGPoint(x: bottom.x + r, y: bottom.y - r * 0.6)
        )
        p.addCurve(
            to: CGPoint(x: bottom.x - r, y: bottom.y),
            control1: CGPoint(x: bottom.x + r, y: bottom.y + r * 1.3),
            control2: CGPoint(x: bottom.x - r, y: bottom.y + r * 1.3)
        )
        p.addCurve(
            to: CGPoint(x: bottom.x, y: bottom.y - r * 2.4),
            control1: CGPoint(x: bottom.x - r, y: bottom.y - r * 0.6),
            control2: CGPoint(x: bottom.x - r * 0.3, y: bottom.y - r * 1.4)
        )
        p.closeSubpath()
        ctx.fill(p, with: .color(.white))
    }

    private func drawStreaks(_ c: CGPoint, _ s: CGFloat, in ctx: inout GraphicsContext) {
        let stroke = s * 0.05
        let dxs: [CGFloat] = [-0.24, -0.08, 0.08, 0.24]
        for (i, dx) in dxs.enumerated() {
            let x = c.x + s * dx
            let y = c.y + s * (0.12 + CGFloat(i % 2) * 0.04)
            var line = Path()
            line.move(to: CGPoint(x: x + s * 0.05, y: y))
            line.addLine(to: CGPoint(x: x - s * 0.05, y: y + s * 0.26))
            ctx.stroke(line, with: .color(.white), style: StrokeStyle(lineWidth: stroke, lineCap: .round))
        }
    }

    private func drawFlakes(_ c: CGPoint, _ s: CGFloat, xs: [CGFloat], y: CGFloat, in ctx: inout GraphicsContext) {
        for dx in xs {
            fillCircle(CGPoint(x: c.x + s * dx, y: c.y + s * y), radius: s * 0.045, in: &ctx)
        }
    }

    private func drawSnowman(_ c: CGPoint, _ s: CGFloat, in ctx: inout GraphicsContext) {
        fillCircle(CGPoint(x: c.x, y: c.y - s * 0.16), radius: s * 0.13, in: &ctx)
        fillCircle(CGPoint(x: c.x, y: c.y + s * 0.13), radius: s * 0.19, in: &ctx)
    }

    private func drawFog(_ c: CGPoint, _ s: CGFloat, in ctx: inout GraphicsContext) {
        let stroke = s * 0.07
        let lines: [(CGFloat, CGFloat)] = [(-0.16, 0.30), (0.0, 0.36), (0.16, 0.26)]
        for (i, pair) in lines.enumerated() {
            let dx: CGFloat = (i == 1) ? -0.04 : 0.04
            var p = Path()
            p.move(to: CGPoint(x: c.x + s * (dx - pair.1), y: c.y + s * pair.0))
            p.addLine(to: CGPoint(x: c.x + s * (dx + pair.1), y: c.y + s * pair.0))
            ctx.stroke(p, with: .color(.white), style: StrokeStyle(lineWidth: stroke, lineCap: .round))
        }
    }

    private func drawBolt(_ c: CGPoint, _ s: CGFloat, in ctx: inout GraphicsContext) {
        var p = Path()
        p.move(to: CGPoint(x: c.x + s * 0.04, y: c.y + s * 0.06))
        p.addLine(to: CGPoint(x: c.x - s * 0.10, y: c.y + s * 0.26))
        p.addLine(to: CGPoint(x: c.x + s * 0.00, y: c.y + s * 0.26))
        p.addLine(to: CGPoint(x: c.x - s * 0.06, y: c.y + s * 0.42))
        p.addLine(to: CGPoint(x: c.x + s * 0.12, y: c.y + s * 0.20))
        p.addLine(to: CGPoint(x: c.x + s * 0.02, y: c.y + s * 0.20))
        p.closeSubpath()
        ctx.fill(p, with: .color(Color(red: 1.0, green: 0xD4 / 255.0, blue: 0x3B / 255.0)))
    }
}

/// 風向き矢印（吹いてくる方向から進行方向へ回転）
public struct WindArrowView: View {
    public let fromDegrees: Double
    public var color: Color = .secondary
    public var size: CGFloat = 12

    public init(fromDegrees: Double, color: Color = .secondary, size: CGFloat = 12) {
        self.fromDegrees = fromDegrees
        self.color = color
        self.size = size
    }

    public var body: some View {
        Image(systemName: "location.north.fill")
            .font(.system(size: size, weight: .semibold))
            .foregroundStyle(color)
            // 北(0°)から吹く風は南(180°)へ向かう
            .rotationEffect(.degrees(fromDegrees + 180))
    }
}
