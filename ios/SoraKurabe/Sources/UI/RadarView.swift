import SwiftUI
import MapKit
import UIKit

public enum NowcastSummaryLogic {
    public static func headline(_ n: Nowcast) -> (title: String, subtitle: String, isWet: Bool) {
        let nowMmh = (n.nowIndex < n.points.count ? n.points[n.nowIndex].mmh : nil) ?? 0
        let future = Array(n.points.dropFirst(min(n.points.count, n.nowIndex + 1)))
        let maxFuture = future.compactMap(\.mmh).max() ?? 0

        if nowMmh > 0 {
            if let stop = future.first(where: { ($0.mmh ?? 0) <= 0 }) {
                return ("いま雨が降っています", "\(stop.time.hhmm)ごろ止む見込み（最大 \(String(format: "%.1f", max(nowMmh, maxFuture)))mm/h）", true)
            }
            return ("いま雨が降っています", "この先1時間も降り続く見込み", true)
        }
        if let start = future.first(where: { ($0.mmh ?? 0) > 0 }) {
            return ("\(start.time.hhmm)ごろから雨の予報", "最大 \(String(format: "%.1f", maxFuture))mm/h（気象庁ナウキャスト）", true)
        }
        return ("この先1時間は雨の心配なし", "気象庁 高解像度降水ナウキャスト", false)
    }
}

private enum RadarLayerOption: String, CaseIterable, Identifiable {
    case rain
    case lightning
    case himawari
    case land
    case inund

    var id: String { rawValue }
    var label: String {
        switch self {
        case .rain: return "雨雲"
        case .lightning: return "雷"
        case .himawari: return "ひまわり"
        case .land: return "土砂キキクル"
        case .inund: return "浸水キキクル"
        }
    }
    var subtitle: String {
        switch self {
        case .rain: return "気象庁 高解像度降水ナウキャスト"
        case .lightning: return "気象庁 雷ナウキャスト（最新実況）"
        case .himawari: return "気象衛星ひまわり 赤外雲画像（最新）"
        case .land: return "気象庁 土砂災害危険度分布（キキクル）"
        case .inund: return "気象庁 浸水害危険度分布（キキクル）"
        }
    }
}

public struct RadarView: View {
    @Environment(\.colorScheme) private var scheme
    @Bindable var vm: WeatherViewModel
    let onOpenCityPicker: () -> Void

    @State private var selectedIndex: Int = 0
    @State private var isPlaying: Bool = false
    @State private var layer: RadarLayerOption = .rain

    public var body: some View {
        Group {
            if let n = vm.radar.data, !n.frames.isEmpty {
                let safeIdx = max(0, min(n.frames.count - 1, selectedIndex))
                let frame = n.frames[safeIdx]
                let summary = NowcastSummaryLogic.headline(n)

                ZStack(alignment: .bottom) {
                    // ネイティブ MapKit + 気象庁 5レイヤー切替タイルオーバーレイ
                    JMARadarMapView(city: vm.city, frame: frame, layer: layer, layerMeta: vm.env.data?.radarLayers)
                        .ignoresSafeArea(edges: .top)

                    // 上部 Liquid Glass レイヤー切替チップ
                    VStack {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(RadarLayerOption.allCases) { opt in
                                    let on = layer == opt
                                    Button {
                                        withAnimation(.snappy(duration: 0.2)) {
                                            layer = opt
                                            if opt != .rain { isPlaying = false }
                                        }
                                    } label: {
                                        Text(opt.label)
                                            .font(.caption.weight(on ? .bold : .semibold))
                                            .foregroundStyle(on ? .white : .primary)
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 7)
                                            .background(
                                                Capsule().fill(on ? Color.accentColor : Color(.systemBackground).opacity(0.86))
                                            )
                                            .shadow(radius: 2)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(.horizontal, 14)
                            .padding(.top, 8)
                        }
                        Spacer()
                    }

                    // 下部 Liquid Glass 浮遊コントロールパネル
                    VStack(spacing: 10) {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(layer == .rain ? summary.title : layer.label)
                                    .font(.subheadline.weight(.bold))
                                Text(layer == .rain ? summary.subtitle : layer.subtitle)
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            Text(layer == .rain ? frame.time.hhmm : "実況")
                                .font(.headline.monospacedDigit())
                                .lineLimit(1)
                                .fixedSize()
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4)
                                .background(
                                    Capsule().fill((layer == .rain && frame.isForecast) ? Color.accentColor.opacity(0.22) : Color.primary.opacity(0.10))
                                )
                        }

                        if layer == .rain {
                        // 5分ごとの降水強度バー（タップで時刻選択）
                        HStack(alignment: .bottom, spacing: 3) {
                            let maxMmh = max(5.0, n.points.compactMap(\.mmh).max() ?? 0)
                            ForEach(Array(n.points.enumerated()), id: \.offset) { idx, pt in
                                let mmh = pt.mmh ?? 0
                                let ratio = min(1.0, mmh / maxMmh)
                                let color = RainLevel.of(mmh).map { SoraColors.rainLevel($0) } ?? Color.secondary.opacity(0.2)
                                RoundedRectangle(cornerRadius: 3, style: .continuous)
                                    .fill(color)
                                    .frame(height: max(5, CGFloat(ratio) * 34))
                                    .overlay {
                                        if idx == safeIdx {
                                            RoundedRectangle(cornerRadius: 3, style: .continuous)
                                                .stroke(Color.primary, lineWidth: 1.5)
                                        }
                                    }
                                    .frame(maxWidth: .infinity)
                                    .contentShape(Rectangle())
                                    .onTapGesture {
                                        isPlaying = false
                                        selectedIndex = idx
                                    }
                            }
                        }
                        .frame(height: 36, alignment: .bottom)

                        // 再生コントロール + スライダー
                        HStack(spacing: 10) {
                            Button {
                                isPlaying.toggle()
                            } label: {
                                Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                                    .frame(width: 28, height: 28)
                            }
                            .liquidGlassButton(prominent: true)

                            Slider(
                                value: Binding(
                                    get: { Double(safeIdx) },
                                    set: {
                                        isPlaying = false
                                        selectedIndex = Int($0.rounded())
                                    }
                                ),
                                in: 0...Double(max(0, n.frames.count - 1)),
                                step: 1
                            )

                            Button("今") {
                                isPlaying = false
                                selectedIndex = n.nowIndex
                            }
                            .font(.caption.weight(.bold))
                            .liquidGlassButton()
                        }

                        // 降水強度凡例
                        HStack(spacing: 4) {
                            Text("mm/h")
                                .font(.system(size: 9))
                                .foregroundStyle(.secondary)
                            ForEach(RainLevel.allCases, id: \.rgb) { lv in
                                HStack(spacing: 2) {
                                    Circle()
                                        .fill(SoraColors.rainLevel(lv))
                                        .frame(width: 7, height: 7)
                                    Text(lv.label)
                                        .font(.system(size: 9).monospacedDigit())
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                        } // if layer == .rain
                    }
                    .padding(14)
                    .liquidGlassCard(cornerRadius: 26)
                    .padding(.horizontal, 14)
                    .padding(.bottom, 12)
                }
                .onAppear {
                    selectedIndex = n.nowIndex
                }
                .onChange(of: n.fetchedAt) { _, _ in
                    selectedIndex = n.nowIndex
                }
                .task(id: isPlaying) {
                    guard isPlaying else { return }
                    while !Task.isCancelled && isPlaying {
                        try? await Task.sleep(for: .milliseconds(550))
                        guard let cur = vm.radar.data, !cur.frames.isEmpty else { break }
                        selectedIndex = (selectedIndex + 1) % cur.frames.count
                    }
                }
            } else if vm.radar.loading {
                ProgressView("雨雲レーダーを読み込み中...")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                VStack(spacing: 12) {
                    Image(systemName: "cloud.rain")
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                    Text(vm.radar.error ?? "雨雲レーダーを取得できませんでした")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Button("再試行") {
                        Task { await vm.refresh() }
                    }
                    .liquidGlassButton(prominent: true)
                }
                .padding()
            }
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                Button(action: onOpenCityPicker) {
                    HStack(spacing: 5) {
                        if vm.isHere {
                            Image(systemName: "location.fill").font(.caption)
                        }
                        Text(vm.city.name).font(.headline)
                        Image(systemName: "chevron.down").font(.caption2.weight(.bold)).foregroundStyle(.secondary)
                    }
                }
            }
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    Task { await vm.refresh() }
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
            }
        }
    }
}

// MARK: - MKMapView + JMA Tile Overlay

private struct JMARadarMapView: UIViewRepresentable {
    let city: City
    let frame: RadarFrame
    let layer: RadarLayerOption
    let layerMeta: RadarLayerMeta?

    func makeCoordinator() -> Coordinator {
        Coordinator()
    }

    func makeUIView(context: Context) -> MKMapView {
        let map = MKMapView()
        map.delegate = context.coordinator
        map.showsCompass = true
        map.showsScale = true
        map.pointOfInterestFilter = .excludingAll
        center(map, on: city, animated: false)
        updateOverlay(map, frame: frame, layer: layer, layerMeta: layerMeta, coordinator: context.coordinator)
        return map
    }

    func updateUIView(_ map: MKMapView, context: Context) {
        if context.coordinator.lastCityID != city.id {
            context.coordinator.lastCityID = city.id
            center(map, on: city, animated: true)
        }
        let key = "\(layer.rawValue)_\(frame.id)_\(layerMeta?.hashValue ?? 0)"
        if context.coordinator.lastFrameID != key {
            updateOverlay(map, frame: frame, layer: layer, layerMeta: layerMeta, coordinator: context.coordinator)
        }
    }

    private func center(_ map: MKMapView, on city: City, animated: Bool) {
        let coord = CLLocationCoordinate2D(latitude: city.lat, longitude: city.lon)
        let region = MKCoordinateRegion(
            center: coord,
            span: MKCoordinateSpan(latitudeDelta: 1.4, longitudeDelta: 1.4)
        )
        map.setRegion(region, animated: animated)
        map.removeAnnotations(map.annotations)
        let pin = MKPointAnnotation()
        pin.coordinate = coord
        pin.title = city.name
        map.addAnnotation(pin)
    }

    private func updateOverlay(_ map: MKMapView, frame: RadarFrame, layer: RadarLayerOption, layerMeta: RadarLayerMeta?, coordinator: Coordinator) {
        coordinator.lastFrameID = "\(layer.rawValue)_\(frame.id)_\(layerMeta?.hashValue ?? 0)"
        let oldOverlays = map.overlays
        let overlay: MKTileOverlay?
        switch layer {
        case .rain:
            overlay = JMARadarTileOverlay(frame: frame)
        case .lightning:
            overlay = layerMeta?.lightningTileURL.map { FixedZoomTileOverlay(template: $0, nativeZ: 6) }
        case .himawari:
            overlay = layerMeta?.himawariTileURL.map { FixedZoomTileOverlay(template: $0, nativeZ: 5) }
        case .land:
            overlay = layerMeta?.landRiskTileURL.map { FixedZoomTileOverlay(template: $0, nativeZ: 6) }
        case .inund:
            overlay = layerMeta?.inundRiskTileURL.map { FixedZoomTileOverlay(template: $0, nativeZ: 6) }
        }
        if let overlay {
            map.addOverlay(overlay, level: .aboveRoads)
        }
        if !oldOverlays.isEmpty {
            map.removeOverlays(oldOverlays)
        }
    }

    final class Coordinator: NSObject, MKMapViewDelegate {
        var lastCityID: String = ""
        var lastFrameID: String = ""

        func mapView(_ mapView: MKMapView, rendererFor overlay: MKOverlay) -> MKOverlayRenderer {
            if let tile = overlay as? MKTileOverlay {
                let renderer = MKTileOverlayRenderer(tileOverlay: tile)
                renderer.alpha = 0.72
                return renderer
            }
            return MKOverlayRenderer(overlay: overlay)
        }
    }
}

// MARK: - Custom Tile Overlay (Overscales z=10 tiles when zoomed in past z=10)

private struct TileResultBox: @unchecked Sendable {
    let call: (Data?, Error?) -> Void
}

private final class JMARadarTileOverlay: MKTileOverlay {
    private static let nativeMaxZ = 10
    private static let nativeMinZ = 4
    nonisolated(unsafe) private static let tileCache: NSCache<NSURL, NSData> = {
        let c = NSCache<NSURL, NSData>()
        c.countLimit = 400
        return c
    }()
    private let radarFrame: RadarFrame

    init(frame: RadarFrame) {
        self.radarFrame = frame
        super.init(urlTemplate: nil)
        self.canReplaceMapContent = false
        self.minimumZ = Self.nativeMinZ
        self.maximumZ = 18
        self.tileSize = CGSize(width: 256, height: 256)
    }

    override func loadTile(at path: MKTileOverlayPath, result: @escaping (Data?, Error?) -> Void) {
        let box = TileResultBox(call: result)
        let z = path.z
        let x = path.x
        let y = path.y

        if z < Self.nativeMinZ {
            box.call(nil, nil)
            return
        }

        // 気象庁ナウキャストは偶数ズーム (z = 4, 6, 8, 10) のみ配信（z=5,7,9 や 11+ は 404 になる）
        // そのため全てのズームを直近以下のネイティブ偶数ズームから切り出し拡大する
        let nativeZ: Int
        if z >= 10 {
            nativeZ = 10
        } else if z >= 8 {
            nativeZ = 8
        } else if z >= 6 {
            nativeZ = 6
        } else {
            nativeZ = 4
        }

        let urlString: String
        let cropInfo: (dz: Int, localX: Int, localY: Int)?
        if z == nativeZ {
            urlString = radarFrame.tileURL(z: z, x: x, y: y)
            cropInfo = nil
        } else {
            let dz = z - nativeZ
            let parentX = x >> dz
            let parentY = y >> dz
            urlString = radarFrame.tileURL(z: nativeZ, x: parentX, y: parentY)
            cropInfo = (dz, x - (parentX << dz), y - (parentY << dz))
        }
        guard let targetURL = URL(string: urlString) else {
            box.call(nil, nil)
            return
        }

        if let cached = Self.tileCache.object(forKey: targetURL as NSURL) as Data? {
            if let c = cropInfo {
                box.call(Self.cropAndScale(pngData: cached, dz: c.dz, localX: c.localX, localY: c.localY), nil)
            } else {
                box.call(cached, nil)
            }
            return
        }

        let task = URLSession.shared.dataTask(with: targetURL) { data, response, _ in
            guard let http = response as? HTTPURLResponse,
                  (200..<300).contains(http.statusCode),
                  let data, !data.isEmpty else {
                box.call(nil, nil)
                return
            }
            Self.tileCache.setObject(data as NSData, forKey: targetURL as NSURL)
            if let c = cropInfo {
                box.call(Self.cropAndScale(pngData: data, dz: c.dz, localX: c.localX, localY: c.localY), nil)
            } else {
                box.call(data, nil)
            }
        }
        task.resume()
    }

    /// 256×256 の親タイル (z=10) から高ズームの該当領域を切り出して 256×256 PNG に拡大する
    private static func cropAndScale(pngData: Data, dz: Int, localX: Int, localY: Int) -> Data? {
        guard let uiImage = UIImage(data: pngData), let cg = uiImage.cgImage else { return nil }
        let scaleDiv = CGFloat(1 << dz)
        let srcW = CGFloat(cg.width) / scaleDiv
        let srcH = CGFloat(cg.height) / scaleDiv
        let cropRect = CGRect(
            x: CGFloat(localX) * srcW,
            y: CGFloat(localY) * srcH,
            width: max(1, srcW),
            height: max(1, srcH)
        )
        guard let cropped = cg.cropping(to: cropRect) else { return nil }

        let outSize = CGSize(width: 256, height: 256)
        let renderer = UIGraphicsImageRenderer(size: outSize)
        let scaled = renderer.image { ctx in
            ctx.cgContext.interpolationQuality = .none
            UIImage(cgImage: cropped).draw(in: CGRect(origin: .zero, size: outSize))
        }
        return scaled.pngData()
    }
}

/// 雷・ひまわり・キキクル用の単一ネイティブズームタイルオーバーレイ（拡大時は親タイルを切り出し拡大）
private final class FixedZoomTileOverlay: MKTileOverlay {
    private let template: String
    private let fixedNativeZ: Int

    init(template: String, nativeZ: Int) {
        self.template = template
        self.fixedNativeZ = nativeZ
        super.init(urlTemplate: nil)
        self.canReplaceMapContent = false
        self.minimumZ = 3
        self.maximumZ = 16
        self.tileSize = CGSize(width: 256, height: 256)
    }

    override func loadTile(at path: MKTileOverlayPath, result: @escaping (Data?, Error?) -> Void) {
        let box = TileResultBox(call: result)
        let z = path.z
        let x = path.x
        let y = path.y
        let targetZ = min(z, fixedNativeZ)
        let dz = max(0, z - targetZ)
        let px = x >> dz
        let py = y >> dz
        let urlStr = template
            .replacingOccurrences(of: "{z}", with: "\(targetZ)")
            .replacingOccurrences(of: "{x}", with: "\(px)")
            .replacingOccurrences(of: "{y}", with: "\(py)")
        guard let url = URL(string: urlStr) else { box.call(nil, nil); return }
        URLSession.shared.dataTask(with: url) { data, resp, _ in
            guard let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode), let data, !data.isEmpty else {
                box.call(nil, nil)
                return
            }
            if dz == 0 {
                box.call(data, nil)
            } else {
                let lx = x - (px << dz)
                let ly = y - (py << dz)
                guard let img = UIImage(data: data), let cg = img.cgImage else { box.call(nil, nil); return }
                let div = CGFloat(1 << dz)
                let sw = CGFloat(cg.width) / div
                let sh = CGFloat(cg.height) / div
                guard let cropped = cg.cropping(to: CGRect(x: CGFloat(lx) * sw, y: CGFloat(ly) * sh, width: max(1, sw), height: max(1, sh))) else {
                    box.call(nil, nil); return
                }
                let out = UIGraphicsImageRenderer(size: CGSize(width: 256, height: 256)).image { ctx in
                    ctx.cgContext.interpolationQuality = .low
                    UIImage(cgImage: cropped).draw(in: CGRect(x: 0, y: 0, width: 256, height: 256))
                }
                box.call(out.pngData(), nil)
            }
        }.resume()
    }
}
