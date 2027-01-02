import MapKit
import SwiftUI

public enum DisasterMapMode: String, CaseIterable, Identifiable, Sendable {
    case quake
    case warning

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .quake: return "地震"
        case .warning: return "警報・注意報"
        }
    }

    public var icon: String {
        switch self {
        case .quake: return "waveform.path.ecg"
        case .warning: return "exclamationmark.triangle.fill"
        }
    }
}

private enum WarningFilter: String, CaseIterable, Identifiable {
    case all = "すべて"
    case severe = "警報以上"
    case nearby = "現在地周辺"

    var id: String { rawValue }
}

private enum SheetDetent: CaseIterable {
    case peek
    case half
    case full

    func height(in total: CGFloat) -> CGFloat {
        switch self {
        case .peek: return min(168, total * 0.24)
        case .half: return total * 0.46
        case .full: return total * 0.80
        }
    }

    var nextOnTap: SheetDetent {
        switch self {
        case .peek: return .half
        case .half: return .full
        case .full: return .peek
        }
    }
}

public struct DisasterTabView: View {
    @Bindable var vm: WeatherViewModel
    @Binding var mode: DisasterMapMode

    public init(vm: WeatherViewModel, mode: Binding<DisasterMapMode>) {
        self.vm = vm
        self._mode = mode
    }

    public var body: some View {
        Group {
            if let bundle = vm.disaster.data {
                DisasterMapView(
                    bundle: bundle,
                    initialMode: mode,
                    city: vm.city,
                    showCloseButton: false,
                    externalMode: $mode,
                    cityAlerts: vm.extras.data?.alerts ?? [],
                    onRefresh: { vm.loadDisaster(force: true) }
                )
            } else if vm.disaster.loading {
                ZStack {
                    WeatherSkyBackground(weatherText: vm.primaryWeatherText)
                    VStack(spacing: 14) {
                        ProgressView()
                            .controlSize(.large)
                        Text("気象庁の地震・警報・津波データを読み込み中…")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.secondary)
                    }
                    .padding(24)
                    .liquidGlassCard(cornerRadius: 22)
                }
            } else {
                ZStack {
                    WeatherSkyBackground(weatherText: vm.primaryWeatherText)
                    VStack(spacing: 14) {
                        Image(systemName: "exclamationmark.shield")
                            .font(.system(size: 40))
                            .foregroundStyle(.secondary)
                        Text("防災データを取得できませんでした")
                            .font(.headline)
                        Text("通信状況を確認して再試行してください")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Button("再試行") { vm.loadDisaster(force: true) }
                            .liquidGlassButton(prominent: true)
                    }
                    .padding(24)
                    .liquidGlassCard(cornerRadius: 24)
                }
            }
        }
        .onAppear {
            if vm.disaster.data == nil {
                vm.loadDisaster(force: false)
            }
        }
    }
}

public struct DisasterMapView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @Environment(\.colorScheme) private var scheme

    let bundle: DisasterBundle
    let city: City
    let showCloseButton: Bool
    var externalMode: Binding<DisasterMapMode>?
    let cityAlerts: [WeatherAlert]
    let onRefresh: (() -> Void)?

    @State private var mode: DisasterMapMode
    @State private var polygons: [JmaRegionPoly] = []
    @State private var polyLoading = true
    @State private var selectedQuakeID: String?
    @State private var quakeDetail: QuakeDetail? = nil
    @State private var detailLoading = false
    @State private var selectedClass10: String? = nil
    @State private var warningFilter: WarningFilter = .all
    @State private var showLegend = false
    @State private var detent: SheetDetent = .half
    @State private var dragOffset: CGFloat = 0
    @State private var pulseActive = false
    @State private var cameraPosition: MapCameraPosition

    public init(
        bundle: DisasterBundle,
        initialMode: DisasterMapMode,
        city: City,
        showCloseButton: Bool = true,
        externalMode: Binding<DisasterMapMode>? = nil,
        cityAlerts: [WeatherAlert] = [],
        onRefresh: (() -> Void)? = nil
    ) {
        self.bundle = bundle
        self.city = city
        self.showCloseButton = showCloseButton
        self.externalMode = externalMode
        self.cityAlerts = cityAlerts
        self.onRefresh = onRefresh
        self._mode = State(initialValue: initialMode)
        let firstQuake = bundle.quakes.first { $0.lat != nil && $0.lon != nil }
        self._selectedQuakeID = State(initialValue: firstQuake?.id ?? bundle.quakes.first?.id)

        if initialMode == .quake, let q = firstQuake, let lat = q.lat, let lon = q.lon {
            self._cameraPosition = State(initialValue: .region(MKCoordinateRegion(
                center: CLLocationCoordinate2D(latitude: lat - 0.8, longitude: lon),
                span: MKCoordinateSpan(latitudeDelta: 6.0, longitudeDelta: 6.0)
            )))
        } else {
            self._cameraPosition = State(initialValue: .region(MKCoordinateRegion(
                center: CLLocationCoordinate2D(latitude: 35.6, longitude: 137.8),
                span: MKCoordinateSpan(latitudeDelta: 13.5, longitudeDelta: 13.5)
            )))
        }
    }

    private var selectedQuake: QuakeItem? {
        bundle.quakes.first { $0.id == selectedQuakeID } ?? bundle.quakes.first
    }

    private var activeTsunami: TsunamiItem? {
        bundle.tsunamis.first { $0.isActive }
    }

    private var filteredWarnings: [PrefWarning] {
        switch warningFilter {
        case .all:
            return bundle.warnings
        case .severe:
            return bundle.warnings.filter { $0.maxLevel >= 3 }
        case .nearby:
            return bundle.warnings.filter { w in
                if w.areaName.contains(city.name) { return true }
                guard let lat = w.lat, let lon = w.lon else { return false }
                return DisasterRepository.distanceKm(lat1: city.lat, lon1: city.lon, lat2: lat, lon2: lon) <= 180
            }
        }
    }

    private var warningCounts: (special: Int, warning: Int, advisory: Int) {
        var sp = 0, w = 0, adv = 0
        for item in bundle.warnings {
            if item.maxLevel >= 5 { sp += 1 }
            else if item.maxLevel >= 3 { w += 1 }
            else if item.maxLevel >= 2 { adv += 1 }
        }
        return (sp, w, adv)
    }

    private var updatedHHMM: String {
        let df = DateFormatter()
        df.locale = Locale(identifier: "ja_JP")
        df.timeZone = TimeZone(identifier: "Asia/Tokyo")
        df.dateFormat = "HH:mm"
        return df.string(from: bundle.fetchedAt)
    }

    public var body: some View {
        let isQuake = mode == .quake
        GeometryReader { geo in
            let sheetH = max(120, min(geo.size.height * 0.85, detent.height(in: geo.size.height) - dragOffset))
            ZStack(alignment: .bottom) {
                // ===== 1. フルスクリーン Apple MapKit + 気象庁公式ポリゴン =====
                fullScreenMap(isQuake: isQuake)
                    .ignoresSafeArea(edges: .top)

                // ===== 2. 上部フローティング Liquid Glass HUD =====
                VStack(spacing: 8) {
                    topControlBar(isQuake: isQuake)
                    currentCityStatusBar
                    if let ts = activeTsunami {
                        activeTsunamiBanner(ts)
                    }
                    if polyLoading {
                        HStack(spacing: 6) {
                            ProgressView().controlSize(.mini)
                            Text("全国区域データを読み込み中…")
                                .font(.caption2.weight(.semibold))
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .liquidGlassCapsule()
                    }
                    Spacer()
                }
                .padding(.horizontal, 14)
                .padding(.top, 8)

                // ===== 3. 右側フローティング地図操作ボタン＆折りたたみ凡例 =====
                VStack(alignment: .trailing, spacing: 8) {
                    Spacer()
                    if showLegend {
                        Group {
                            if isQuake {
                                eqLegendGlassView
                            } else {
                                jmaWarningLegendGlassView
                            }
                        }
                        .transition(.scale(scale: 0.92, anchor: .bottomTrailing).combined(with: .opacity))
                    }
                    HStack(alignment: .bottom, spacing: 8) {
                        Spacer()
                        VStack(spacing: 8) {
                            mapGlassButton(icon: "location.fill", label: "現在地") {
                                focusCurrentCity()
                            }
                            mapGlassButton(icon: "globe.asia.australia.fill", label: "全国") {
                                focusJapan()
                            }
                            mapGlassButton(
                                icon: showLegend ? "xmark" : "list.bullet.rectangle",
                                label: "凡例",
                                active: showLegend
                            ) {
                                withAnimation(.snappy(duration: 0.22)) { showLegend.toggle() }
                            }
                        }
                    }
                }
                .padding(.trailing, 14)
                .padding(.bottom, sheetH + 12)

                // ===== 4. 3段階ドラッグ可能な Liquid Glass ボトムシート =====
                bottomSheetView(isQuake: isQuake, height: sheetH, totalHeight: geo.size.height)
            }
        }
        .toolbar(.hidden, for: .navigationBar)
        .task {
            polyLoading = true
            polygons = await DisasterRepository.loadRegionPolygons()
            polyLoading = false
        }
        .task(id: "\(mode.rawValue)_\(selectedQuakeID ?? "")") {
            if mode == .quake, let jf = selectedQuake?.jsonFile {
                detailLoading = true
                quakeDetail = await DisasterRepository.loadQuakeDetail(jsonFile: jf)
                detailLoading = false
            } else {
                quakeDetail = nil
            }
        }
        .onAppear {
            withAnimation(.easeOut(duration: 1.8).repeatForever(autoreverses: false)) {
                pulseActive = true
            }
        }
        .onChange(of: mode) { _, newMode in
            externalMode?.wrappedValue = newMode
            if newMode == .quake, let q = selectedQuake, let lat = q.lat, let lon = q.lon {
                animateCamera(lat: lat - 0.8, lon: lon, span: 6.0)
            } else {
                focusJapan()
            }
        }
    }

    // MARK: - Full-Screen Map

    @ViewBuilder
    private func fullScreenMap(isQuake: Bool) -> some View {
        Map(position: $cameraPosition) {
            // 発表なし区域は薄い輪郭のみ、震度・警報あり区域だけ鮮やかに強調表示
            ForEach(polygons) { poly in
                let activeColor = activePolygonColor(poly: poly, isQuake: isQuake)
                let isSel = (!isQuake && poly.code == selectedClass10)
                let fillCol: Color = activeColor ?? (scheme == .dark ? Color.white.opacity(0.035) : Color.black.opacity(0.025))
                let strokeCol: Color = isSel
                    ? Color.cyan
                    : (activeColor != nil
                        ? (scheme == .dark ? Color.white.opacity(0.45) : Color.black.opacity(0.35))
                        : Color.secondary.opacity(scheme == .dark ? 0.24 : 0.28))
                let strokeW: CGFloat = isSel ? 2.6 : (activeColor != nil ? 1.1 : 0.55)

                ForEach(Array(poly.rings.enumerated()), id: \.offset) { _, ring in
                    MapPolygon(coordinates: ring.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lon) })
                        .foregroundStyle(fillCol)
                        .stroke(strokeCol, lineWidth: strokeW)
                }
            }

            // 現在地（選択中の市区町村）マーカー
            Annotation(city.name, coordinate: CLLocationCoordinate2D(latitude: city.lat, longitude: city.lon)) {
                ZStack {
                    Circle()
                        .fill(Color.accentColor.opacity(0.24))
                        .frame(width: 24, height: 24)
                    Circle()
                        .fill(Color.white)
                        .frame(width: 12, height: 12)
                    Circle()
                        .fill(Color.accentColor)
                        .frame(width: 8, height: 8)
                }
                .shadow(color: Color.accentColor.opacity(0.45), radius: 4)
            }

            // 地震モード：パルス波紋付き震源マーカー＋情報チップ
            if isQuake, let q = selectedQuake, let lat = q.lat, let lon = q.lon {
                let coord = CLLocationCoordinate2D(latitude: lat, longitude: lon)
                let qColor = eqIntensityColor(q.maxIntensity)
                MapCircle(center: coord, radius: 48_000)
                    .foregroundStyle(qColor.opacity(0.14))
                    .stroke(qColor.opacity(0.65), lineWidth: 1.5)

                Annotation("", coordinate: coord) {
                    VStack(spacing: 4) {
                        ZStack {
                            Circle()
                                .stroke(qColor.opacity(pulseActive ? 0.0 : 0.75), lineWidth: 2.5)
                                .frame(width: pulseActive ? 46 : 16, height: pulseActive ? 46 : 16)
                            Image(systemName: "xmark")
                                .font(.system(size: 20, weight: .black))
                                .foregroundStyle(.white)
                                .scaleEffect(1.24)
                            Image(systemName: "xmark")
                                .font(.system(size: 18, weight: .heavy))
                                .foregroundStyle(Color(hex: 0xFF2800))
                        }
                        Text("震度\(DisasterRepository.formatIntensityLabel(q.maxIntensity)) · M\(q.magnitude)")
                            .font(.system(size: 10, weight: .bold).monospacedDigit())
                            .foregroundStyle(.white)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 3)
                            .background(Capsule().fill(Color.black.opacity(0.78)))
                            .overlay(Capsule().stroke(qColor.opacity(0.85), lineWidth: 1))
                            .fixedSize()
                    }
                }
            }
        }
        .mapStyle(.standard(elevation: .flat, pointsOfInterest: .excludingAll))
    }

    // MARK: - Floating Top HUD

    private func topControlBar(isQuake: Bool) -> some View {
        HStack(spacing: 8) {
            if showCloseButton {
                Button { dismiss() } label: {
                    Image(systemName: "xmark")
                        .font(.subheadline.weight(.bold))
                        .frame(width: 36, height: 36)
                        .liquidGlassCapsule(interactive: true)
                }
                .buttonStyle(.plain)
            }

            // モード切替セグメント（Liquid Glass カプセル）
            HStack(spacing: 3) {
                ForEach(DisasterMapMode.allCases) { m in
                    let sel = mode == m
                    Button {
                        withAnimation(.snappy(duration: 0.22)) { mode = m }
                    } label: {
                        HStack(spacing: 5) {
                            Image(systemName: m.icon)
                                .font(.caption.weight(.bold))
                            Text(m.label)
                                .font(.caption.weight(.bold))
                                .lineLimit(1)
                                .fixedSize()
                        }
                        .foregroundStyle(sel ? Color.white : Color.primary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .padding(.horizontal, 10)
                        .background(
                            Capsule().fill(sel ? Color.accentColor : Color.clear)
                        )
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(3)
            .liquidGlassCapsule()

            if let onRefresh {
                Button(action: onRefresh) {
                    Image(systemName: "arrow.clockwise")
                        .font(.subheadline.weight(.semibold))
                        .frame(width: 36, height: 36)
                        .liquidGlassCapsule(interactive: true)
                }
                .buttonStyle(.plain)
            }

            Button {
                let urlStr = isQuake ? DisasterRepository.yahooQuakeURL : DisasterRepository.jmaWarnMapURL
                if let u = URL(string: urlStr) { openURL(u) }
            } label: {
                Image(systemName: "arrow.up.right.square")
                    .font(.subheadline.weight(.semibold))
                    .frame(width: 36, height: 36)
                    .liquidGlassCapsule(interactive: true)
            }
            .buttonStyle(.plain)
        }
    }

    private var currentCityStatusBar: some View {
        let maxLvl = cityAlerts.map(\.level).max() ?? 0
        let hasAlerts = !cityAlerts.isEmpty
        let tint: Color? = hasAlerts ? jmaWarningColor(maxLvl) : nil

        return Button {
            focusCurrentCity()
        } label: {
            HStack(spacing: 8) {
                Image(systemName: hasAlerts ? "exclamationmark.shield.fill" : "checkmark.shield.fill")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(hasAlerts ? jmaWarningColor(maxLvl) : Color.green)
                Text(
                    hasAlerts
                        ? "\(city.name)：\(cityAlerts.map(\.name).joined(separator: "・"))"
                        : "\(city.name)：発表中の警報・注意報なし"
                )
                .font(.caption.weight(.semibold))
                .foregroundStyle(.primary)
                .lineLimit(1)
                Spacer(minLength: 4)
                Text("\(updatedHHMM)更新")
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.secondary)
                    .fixedSize()
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .liquidGlassCapsule(tint: tint, interactive: true)
        }
        .buttonStyle(.plain)
    }

    private func activeTsunamiBanner(_ ts: TsunamiItem) -> some View {
        let bg = tsunamiColor(ts.level)
        return HStack(spacing: 8) {
            Image(systemName: "water.waves")
                .font(.subheadline.weight(.bold))
                .foregroundStyle(.white)
            VStack(alignment: .leading, spacing: 1) {
                Text("\(ts.title) 発表中")
                    .font(.caption.weight(.heavy))
                    .foregroundStyle(.white)
                Text("\(ts.epicenter) \(ts.timeText) · \(ts.kinds.first ?? "")")
                    .font(.caption2)
                    .foregroundStyle(.white.opacity(0.9))
                    .lineLimit(1)
            }
            Spacer()
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(bg))
        .shadow(color: bg.opacity(0.45), radius: 8, y: 3)
    }

    private func mapGlassButton(icon: String, label: String, active: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(active ? Color.white : Color.primary)
                .frame(width: 40, height: 40)
                .background(active ? AnyShapeStyle(Color.accentColor) : AnyShapeStyle(Color.clear), in: Circle())
                .liquidGlassCapsule(tint: active ? Color.accentColor : nil, interactive: true)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }

    // MARK: - 3-Stage Draggable Liquid Glass Bottom Sheet

    private func bottomSheetView(isQuake: Bool, height: CGFloat, totalHeight: CGFloat) -> some View {
        VStack(spacing: 0) {
            // ドラッグハンドル領域
            VStack(spacing: 6) {
                Capsule()
                    .fill(Color.secondary.opacity(0.45))
                    .frame(width: 40, height: 5)
                    .padding(.top, 10)
            }
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
            .onTapGesture {
                withAnimation(.spring(response: 0.34, dampingFraction: 0.84)) {
                    detent = detent.nextOnTap
                }
            }
            .gesture(
                DragGesture(minimumDistance: 6)
                    .onChanged { val in
                        dragOffset = val.translation.height
                    }
                    .onEnded { val in
                        let projected = detent.height(in: totalHeight) - val.predictedEndTranslation.height
                        let candidates = SheetDetent.allCases
                        let nearest = candidates.min {
                            abs($0.height(in: totalHeight) - projected) < abs($1.height(in: totalHeight) - projected)
                        } ?? .half
                        withAnimation(.spring(response: 0.34, dampingFraction: 0.84)) {
                            detent = nearest
                            dragOffset = 0
                        }
                    }
            )

            ScrollView(showsIndicators: false) {
                LazyVStack(spacing: 10) {
                    if isQuake {
                        quakeSheetContent
                    } else {
                        warningSheetContent
                    }
                }
                .padding(.horizontal, 14)
                .padding(.top, 8)
                .padding(.bottom, 28)
            }
        }
        .frame(height: height)
        .frame(maxWidth: .infinity)
        .background {
            let shape = UnevenRoundedRectangle(
                topLeadingRadius: 28,
                bottomLeadingRadius: 0,
                bottomTrailingRadius: 0,
                topTrailingRadius: 28,
                style: .continuous
            )
            shape
                .fill(.ultraThinMaterial)
                .overlay(
                    shape.fill(scheme == .dark ? Color.black.opacity(0.28) : Color.white.opacity(0.45))
                )
                .overlay(alignment: .top) {
                    shape.strokeBorder(
                        LinearGradient(
                            colors: [.white.opacity(scheme == .dark ? 0.25 : 0.65), .clear],
                            startPoint: .top,
                            endPoint: .bottom
                        ),
                        lineWidth: 0.9
                    )
                }
                .shadow(color: .black.opacity(0.20), radius: 18, y: -4)
        }
    }

    // MARK: - Quake Sheet Content

    @ViewBuilder
    private var quakeSheetContent: some View {
        if let q = selectedQuake {
            eqSelectedHeroCard(q)
        } else {
            emptyGlassCard("最近の地震情報はありません", icon: "checkmark.circle")
        }

        // 津波ステータスカード
        tsunamiStatusCard

        // 各地の震度（気象庁詳細）
        if let prefs = quakeDetail?.prefIntensities, !prefs.isEmpty {
            sectionHeader("各地の震度", trailing: "気象庁 詳細")
            ForEach(prefs.prefix(8)) { p in
                HStack(alignment: .top, spacing: 10) {
                    eqIntensityBox(p.maxInt, size: 36)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(p.prefName)
                            .font(.subheadline.weight(.bold))
                        Text(p.cities.prefix(10).map { "\($0.name)(\(DisasterRepository.formatIntensityLabel($0.maxInt)))" }.joined(separator: "・"))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    Spacer(minLength: 0)
                }
                .padding(12)
                .liquidGlassCard(cornerRadius: 16)
            }
        }

        // 直近の地震履歴
        sectionHeader("最近の地震履歴", trailing: "\(bundle.quakes.count)件")
        ForEach(bundle.quakes) { q in
            let isSel = q.id == selectedQuake?.id
            let dist = q.lat.flatMap { qlat in q.lon.map { qlon in DisasterRepository.distanceKm(lat1: city.lat, lon1: city.lon, lat2: qlat, lon2: qlon) } }
            Button {
                focusQuake(q)
            } label: {
                HStack(spacing: 12) {
                    eqIntensityBox(q.maxIntensity, size: 42)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(q.epicenter)
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        HStack(spacing: 8) {
                            Text(q.timeText)
                            Text("M\(q.magnitude)")
                                .foregroundStyle(Color.accentColor)
                                .fontWeight(.bold)
                            if let d = q.depthKm {
                                Text("深さ\(d)km")
                            }
                            if let dist {
                                Text("約\(dist)km")
                            }
                        }
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.tertiary)
                }
                .padding(12)
                .liquidGlassCard(cornerRadius: 16, tint: isSel ? eqIntensityColor(q.maxIntensity) : nil)
                .overlay(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .stroke(isSel ? eqIntensityColor(q.maxIntensity).opacity(0.85) : .clear, lineWidth: 1.5)
                )
            }
            .buttonStyle(.plain)
        }
    }

    @ViewBuilder
    private func eqSelectedHeroCard(_ q: QuakeItem) -> some View {
        let c = eqIntensityColor(q.maxIntensity)
        let tsunami = quakeDetail?.tsunamiText
        let tsunamiSafe = tsunami?.contains("心配はありません") == true
        let dist = q.lat.flatMap { qlat in q.lon.map { qlon in DisasterRepository.distanceKm(lat1: city.lat, lon1: city.lon, lat2: qlat, lon2: qlon) } }

        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                eqIntensityBox(q.maxIntensity, size: 56)
                VStack(alignment: .leading, spacing: 4) {
                    Text(q.epicenter)
                        .font(.headline.weight(.bold))
                        .lineLimit(2)
                    HStack(spacing: 6) {
                        metaBadge(q.timeText, tint: .secondary)
                        metaBadge("M\(q.magnitude)", tint: Color.accentColor)
                        if let d = q.depthKm {
                            metaBadge("深さ\(d)km", tint: .secondary)
                        }
                    }
                    if let dist {
                        Label("\(city.name)から約 \(dist) km", systemImage: "location.north.line")
                            .font(.caption2.weight(.semibold).monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer(minLength: 0)
            }

            if detailLoading {
                HStack(spacing: 6) {
                    ProgressView().controlSize(.mini)
                    Text("気象庁から各地の震度詳細を取得中…")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            } else if let tsunami {
                HStack(spacing: 6) {
                    Image(systemName: tsunamiSafe ? "checkmark.circle.fill" : "exclamationmark.triangle.fill")
                        .font(.caption.weight(.bold))
                    Text(tsunami)
                        .font(.caption.weight(.bold))
                        .fixedSize(horizontal: false, vertical: true)
                }
                .foregroundStyle(tsunamiSafe ? Color.green : Color.red)
                .padding(.horizontal, 10)
                .padding(.vertical, 7)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .fill((tsunamiSafe ? Color.green : Color.red).opacity(0.14))
                )
            }
        }
        .padding(14)
        .liquidGlassCard(cornerRadius: 20, tint: c)
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .stroke(c.opacity(0.65), lineWidth: 1.2)
        )
    }

    @ViewBuilder
    private var tsunamiStatusCard: some View {
        if let active = activeTsunami {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    Image(systemName: "water.waves")
                        .foregroundStyle(.white)
                    Text("津波情報：\(active.title)（\(active.status)）")
                        .font(.subheadline.weight(.heavy))
                        .foregroundStyle(.white)
                    Spacer()
                }
                Text("\(active.epicenter) M\(active.magnitude) · \(active.timeText)")
                    .font(.caption)
                    .foregroundStyle(.white.opacity(0.9))
                if !active.kinds.isEmpty {
                    Text(active.kinds.joined(separator: " / "))
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.white)
                }
            }
            .padding(12)
            .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(tsunamiColor(active.level)))
        } else {
            HStack(spacing: 10) {
                Image(systemName: "water.waves")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.teal)
                    .frame(width: 28, height: 28)
                    .background(Circle().fill(Color.teal.opacity(0.14)))
                VStack(alignment: .leading, spacing: 2) {
                    Text("現在、発表中の津波警報・注意報はありません")
                        .font(.caption.weight(.bold))
                    if let latest = bundle.tsunamis.first {
                        Text("直近履歴：\(latest.timeText) \(latest.epicenter)（\(latest.title)）")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 0)
            }
            .padding(11)
            .liquidGlassCard(cornerRadius: 16)
        }
    }

    // MARK: - Warning Sheet Content

    @ViewBuilder
    private var warningSheetContent: some View {
        // 1) 現在地の警報カード
        let maxLvl = cityAlerts.map(\.level).max() ?? 0
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Image(systemName: cityAlerts.isEmpty ? "checkmark.shield.fill" : "exclamationmark.triangle.fill")
                    .foregroundStyle(cityAlerts.isEmpty ? Color.green : jmaWarningColor(maxLvl))
                Text("\(city.name)の防災ステータス")
                    .font(.subheadline.weight(.bold))
                Spacer()
                Text("\(updatedHHMM)更新")
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
            if cityAlerts.isEmpty {
                Text("現在、警報・注意報は発表されていません。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(cityAlerts) { a in
                            warningChip(a)
                        }
                    }
                }
            }
        }
        .padding(14)
        .liquidGlassCard(cornerRadius: 20, tint: cityAlerts.isEmpty ? nil : jmaWarningColor(maxLvl))

        // 2) 全国KPIサマリー（特別警報 / 警報 / 注意報）
        let counts = warningCounts
        HStack(spacing: 8) {
            kpiPill(title: "特別警報", count: counts.special, color: Color(hex: 0x9333EA))
            kpiPill(title: "警報", count: counts.warning, color: Color(hex: 0xEF4444))
            kpiPill(title: "注意報", count: counts.advisory, color: Color(hex: 0xEAB308))
        }

        // 3) フィルタチップ
        HStack(spacing: 6) {
            ForEach(WarningFilter.allCases) { f in
                let sel = warningFilter == f
                Button {
                    withAnimation(.snappy(duration: 0.2)) { warningFilter = f }
                } label: {
                    Text(f.rawValue)
                        .font(.caption.weight(sel ? .bold : .medium))
                        .foregroundStyle(sel ? Color.white : Color.primary)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(Capsule().fill(sel ? Color.accentColor : Color.secondary.opacity(0.14)))
                }
                .buttonStyle(.plain)
            }
            Spacer()
            Text("\(filteredWarnings.count)地域")
                .font(.caption2.monospacedDigit())
                .foregroundStyle(.secondary)
        }
        .padding(.top, 2)

        // 4) 地域別カード
        if filteredWarnings.isEmpty {
            emptyGlassCard(
                warningFilter == .all ? "現在、全国に発表中の警報・注意報はありません" : "該当する地域の発表はありません",
                icon: "checkmark.shield"
            )
        } else {
            ForEach(filteredWarnings) { w in
                let isSel = selectedClass10 != nil && w.class10Codes.contains(selectedClass10!)
                let lvlColor = jmaWarningColor(w.maxLevel)
                let dist = w.lat.flatMap { lat in w.lon.map { lon in DisasterRepository.distanceKm(lat1: city.lat, lon1: city.lon, lat2: lat, lon2: lon) } }
                Button {
                    focusWarning(w)
                } label: {
                    HStack(spacing: 10) {
                        Capsule()
                            .fill(lvlColor)
                            .frame(width: 5)
                            .padding(.vertical, 2)
                        VStack(alignment: .leading, spacing: 6) {
                            HStack {
                                Text(w.areaName)
                                    .font(.subheadline.weight(.bold))
                                    .foregroundStyle(.primary)
                                Spacer()
                                if let dist {
                                    Text("約\(dist)km")
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                }
                            }
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 5) {
                                    ForEach(w.alerts) { a in
                                        warningChip(a)
                                    }
                                }
                            }
                        }
                    }
                    .padding(12)
                    .liquidGlassCard(cornerRadius: 16, tint: isSel ? lvlColor : nil)
                    .overlay(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .stroke(isSel ? lvlColor : .clear, lineWidth: 1.5)
                    )
                }
                .buttonStyle(.plain)
            }
        }
    }

    // MARK: - Helper Views

    private func sectionHeader(_ title: String, trailing: String? = nil) -> some View {
        HStack {
            Text(title)
                .font(.caption.weight(.bold))
                .foregroundStyle(.secondary)
            Spacer()
            if let trailing {
                Text(trailing)
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.tertiary)
            }
        }
        .padding(.top, 4)
        .padding(.horizontal, 2)
    }

    private func metaBadge(_ text: String, tint: Color) -> some View {
        Text(text)
            .font(.caption2.weight(.bold).monospacedDigit())
            .foregroundStyle(tint == .secondary ? .secondary : tint)
            .padding(.horizontal, 7)
            .padding(.vertical, 3)
            .background(Capsule().fill(tint.opacity(0.14)))
            .fixedSize()
    }

    private func warningChip(_ a: WeatherAlert) -> some View {
        Text(a.name)
            .font(.caption2.weight(.bold))
            .foregroundStyle(a.level == 2 ? Color.black : Color.white)
            .lineLimit(1)
            .fixedSize()
            .padding(.horizontal, 8)
            .padding(.vertical, 4)
            .background(RoundedRectangle(cornerRadius: 7, style: .continuous).fill(jmaWarningColor(a.level)))
    }

    private func kpiPill(title: String, count: Int, color: Color) -> some View {
        VStack(spacing: 2) {
            Text(title)
                .font(.caption2.weight(.semibold))
                .foregroundStyle(.secondary)
            Text("\(count)")
                .font(.title3.weight(.heavy).monospacedDigit())
                .foregroundStyle(count > 0 ? color : .secondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 8)
        .liquidGlassCard(cornerRadius: 14, tint: count > 0 ? color : nil)
    }

    private func emptyGlassCard(_ text: String, icon: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: icon)
                .foregroundStyle(.green)
            Text(text)
                .font(.caption.weight(.medium))
                .foregroundStyle(.secondary)
            Spacer()
        }
        .padding(14)
        .liquidGlassCard(cornerRadius: 16)
    }

    @ViewBuilder
    private func eqIntensityBox(_ raw: String, size: CGFloat) -> some View {
        let label = DisasterRepository.formatIntensityLabel(raw)
        let bg = eqIntensityColor(label)
        let fg: Color = (label == "4" || label == "5弱") ? .black : .white
        VStack(spacing: 0) {
            if size >= 48 {
                Text("最大震度")
                    .font(.system(size: 9, weight: .bold))
                    .foregroundStyle(fg.opacity(0.85))
            }
            Text(label)
                .font(.system(size: size >= 48 ? 20 : 14, weight: .heavy))
                .foregroundStyle(fg)
                .lineLimit(1)
                .fixedSize()
        }
        .frame(width: size, height: size)
        .background(RoundedRectangle(cornerRadius: size * 0.24, style: .continuous).fill(bg))
        .shadow(color: bg.opacity(0.35), radius: 5, y: 2)
    }

    private var jmaWarningLegendGlassView: some View {
        VStack(alignment: .leading, spacing: 4) {
            legendRow(Color(hex: 0x0C000C), "特別警報（レベル5）")
            legendRow(Color(hex: 0xAA00AA), "危険警報（レベル4）")
            legendRow(Color(hex: 0xFF2800), "警報（レベル3）")
            legendRow(Color(hex: 0xF2E700), "注意報（レベル2）")
        }
        .padding(10)
        .liquidGlassCard(cornerRadius: 14)
    }

    private func legendRow(_ color: Color, _ label: String) -> some View {
        HStack(spacing: 6) {
            RoundedRectangle(cornerRadius: 3)
                .fill(color)
                .overlay(RoundedRectangle(cornerRadius: 3).stroke(Color.secondary.opacity(0.4), lineWidth: 0.5))
                .frame(width: 11, height: 11)
            Text(label)
                .font(.system(size: 10, weight: .semibold))
                .foregroundStyle(.primary)
                .fixedSize()
        }
    }

    private var eqLegendGlassView: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("震度階級")
                .font(.system(size: 9, weight: .bold))
                .foregroundStyle(.secondary)
            HStack(spacing: 3) {
                ForEach(["1", "2", "3", "4", "5弱", "5強", "6弱", "6強", "7"], id: \.self) { s in
                    Text(s)
                        .font(.system(size: 9, weight: .bold))
                        .foregroundStyle((s == "4" || s == "5弱") ? .black : .white)
                        .padding(.horizontal, 4)
                        .padding(.vertical, 3)
                        .background(RoundedRectangle(cornerRadius: 4).fill(eqIntensityColor(s)))
                }
            }
        }
        .padding(8)
        .liquidGlassCard(cornerRadius: 14)
    }

    // MARK: - Camera & Colors

    private func activePolygonColor(poly: JmaRegionPoly, isQuake: Bool) -> Color? {
        if isQuake {
            guard let inten = quakeDetail?.areaIntensities[poly.code] else { return nil }
            return eqIntensityColor(inten).opacity(0.76)
        } else {
            guard let cw = bundle.warningsByClass10[poly.code] else { return nil }
            if warningFilter == .severe && cw.maxLevel < 3 { return nil }
            return jmaWarningColor(cw.maxLevel).opacity(0.74)
        }
    }

    private func animateCamera(lat: Double, lon: Double, span: Double) {
        withAnimation(.easeInOut(duration: 0.45)) {
            cameraPosition = .region(MKCoordinateRegion(
                center: CLLocationCoordinate2D(latitude: lat, longitude: lon),
                span: MKCoordinateSpan(latitudeDelta: span, longitudeDelta: span)
            ))
        }
    }

    private func focusCurrentCity() {
        animateCamera(lat: city.lat - 0.35, lon: city.lon, span: 2.8)
    }

    private func focusJapan() {
        animateCamera(lat: 35.6, lon: 137.8, span: 13.5)
    }

    private func focusQuake(_ q: QuakeItem) {
        selectedQuakeID = q.id
        if detent == .full {
            withAnimation(.spring(response: 0.34, dampingFraction: 0.84)) { detent = .half }
        }
        guard let lat = q.lat, let lon = q.lon else { return }
        animateCamera(lat: lat - 0.6, lon: lon, span: 5.0)
    }

    private func focusWarning(_ w: PrefWarning) {
        let code = w.class10Codes.first
        selectedClass10 = code
        if detent == .full {
            withAnimation(.spring(response: 0.34, dampingFraction: 0.84)) { detent = .half }
        }
        if let code, let poly = polygons.first(where: { $0.code == code }) {
            animateCamera(lat: poly.centerLat - 0.4, lon: poly.centerLon, span: 4.0)
        } else if let lat = w.lat, let lon = w.lon {
            animateCamera(lat: lat - 0.4, lon: lon, span: 4.5)
        }
    }

    private func tsunamiColor(_ level: Int) -> Color {
        switch level {
        case 4...: return Color(hex: 0x9333EA)
        case 3: return Color(hex: 0xDC2626)
        case 2: return Color(hex: 0xD97706)
        default: return Color.teal
        }
    }

    private func jmaWarningColor(_ level: Int) -> Color {
        switch level {
        case 5...: return Color(hex: 0x0C000C)
        case 4: return Color(hex: 0xAA00AA)
        case 3: return Color(hex: 0xFF2800)
        case 2: return Color(hex: 0xF2E700)
        default: return Color(hex: 0xC8CED6)
        }
    }

    private func eqIntensityColor(_ raw: String) -> Color {
        switch DisasterRepository.formatIntensityLabel(raw) {
        case "7": return Color(hex: 0xB40068)
        case "6強": return Color(hex: 0xA50021)
        case "6弱": return Color(hex: 0xFF2800)
        case "5強": return Color(hex: 0xFF9900)
        case "5弱": return Color(hex: 0xFFE600)
        case "4": return Color(hex: 0xFAE696)
        case "3": return Color(hex: 0x0041FF)
        case "2": return Color(hex: 0x00AAFF)
        case "1": return Color(hex: 0x4A7298)
        default: return Color(hex: 0x334155)
        }
    }
}
