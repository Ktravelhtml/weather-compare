import SwiftUI
import MapKit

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

public struct RadarView: View {
    @Environment(\.colorScheme) private var scheme
    @Bindable var vm: WeatherViewModel
    let onOpenCityPicker: () -> Void

    @State private var selectedIndex: Int = 0
    @State private var isPlaying: Bool = false

    public var body: some View {
        Group {
            if let n = vm.radar.data, !n.frames.isEmpty {
                let safeIdx = max(0, min(n.frames.count - 1, selectedIndex))
                let frame = n.frames[safeIdx]
                let summary = NowcastSummaryLogic.headline(n)

                ZStack(alignment: .bottom) {
                    // ネイティブ MapKit + 気象庁ナウキャスト PNG タイルオーバーレイ
                    JMARadarMapView(city: vm.city, frame: frame)
                        .ignoresSafeArea(edges: .top)

                    // 下部 Liquid Glass 浮遊コントロールパネル
                    VStack(spacing: 10) {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(summary.title)
                                    .font(.subheadline.weight(.bold))
                                Text(summary.subtitle)
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            Text(frame.time.hhmm)
                                .font(.headline.monospacedDigit())
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4)
                                .background(
                                    Capsule().fill(frame.isForecast ? Color.accentColor.opacity(0.22) : Color.primary.opacity(0.10))
                                )
                        }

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
        updateOverlay(map, frame: frame, coordinator: context.coordinator)
        return map
    }

    func updateUIView(_ map: MKMapView, context: Context) {
        if context.coordinator.lastCityID != city.id {
            context.coordinator.lastCityID = city.id
            center(map, on: city, animated: true)
        }
        if context.coordinator.lastFrameID != frame.id {
            updateOverlay(map, frame: frame, coordinator: context.coordinator)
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

    private func updateOverlay(_ map: MKMapView, frame: RadarFrame, coordinator: Coordinator) {
        coordinator.lastFrameID = frame.id
        let template = "https://www.jma.go.jp/bosai/jmatile/data/nowc/\(frame.basetime)/none/\(frame.validtime)/surf/hrpns/{z}/{x}/{y}.png"
        let overlay = MKTileOverlay(urlTemplate: template)
        overlay.canReplaceMapContent = false
        overlay.maximumZ = 10
        overlay.minimumZ = 4
        let oldOverlays = map.overlays
        map.addOverlay(overlay, level: .aboveRoads)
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
