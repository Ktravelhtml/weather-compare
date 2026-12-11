import MapKit
import SwiftUI

public enum DisasterMapMode: String, CaseIterable, Identifiable, Sendable {
    case quake
    case warning

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .quake: return "地震（EQMonitor風）"
        case .warning: return "気象警報・注意報"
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
                DisasterMapView(bundle: bundle, initialMode: mode, city: vm.city, showCloseButton: false, externalMode: $mode)
            } else if vm.disaster.loading {
                NavigationStack {
                    ProgressView("気象庁の地震・警報データを読み込み中…")
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .navigationTitle("防災マップ")
                        .navigationBarTitleDisplayMode(.inline)
                }
            } else {
                NavigationStack {
                    VStack(spacing: 12) {
                        Image(systemName: "exclamationmark.shield")
                            .font(.largeTitle)
                            .foregroundStyle(.secondary)
                        Text("地震・警報データを取得できませんでした")
                            .font(.headline)
                        Button("再試行") { vm.loadDisaster(force: true) }
                            .liquidGlassButton(prominent: true)
                    }
                    .navigationTitle("防災マップ")
                    .navigationBarTitleDisplayMode(.inline)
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

    let bundle: DisasterBundle
    let city: City
    let showCloseButton: Bool
    var externalMode: Binding<DisasterMapMode>?
    @State private var mode: DisasterMapMode
    @State private var polygons: [JmaRegionPoly] = []
    @State private var polyLoading = true
    @State private var selectedQuakeID: String?
    @State private var quakeDetail: QuakeDetail? = nil
    @State private var detailLoading = false
    @State private var selectedClass10: String? = nil
    @State private var cameraPosition: MapCameraPosition

    public init(
        bundle: DisasterBundle,
        initialMode: DisasterMapMode,
        city: City,
        showCloseButton: Bool = true,
        externalMode: Binding<DisasterMapMode>? = nil
    ) {
        self.bundle = bundle
        self.city = city
        self.showCloseButton = showCloseButton
        self.externalMode = externalMode
        self._mode = State(initialValue: initialMode)
        let firstQuake = bundle.quakes.first { $0.lat != nil && $0.lon != nil }
        self._selectedQuakeID = State(initialValue: firstQuake?.id ?? bundle.quakes.first?.id)

        if initialMode == .quake, let q = firstQuake, let lat = q.lat, let lon = q.lon {
            self._cameraPosition = State(initialValue: .region(MKCoordinateRegion(
                center: CLLocationCoordinate2D(latitude: lat, longitude: lon),
                span: MKCoordinateSpan(latitudeDelta: 5.5, longitudeDelta: 5.5)
            )))
        } else {
            self._cameraPosition = State(initialValue: .region(MKCoordinateRegion(
                center: CLLocationCoordinate2D(latitude: 36.8, longitude: 138.0),
                span: MKCoordinateSpan(latitudeDelta: 13.5, longitudeDelta: 13.5)
            )))
        }
    }

    private var selectedQuake: QuakeItem? {
        bundle.quakes.first { $0.id == selectedQuakeID } ?? bundle.quakes.first
    }

    public var body: some View {
        let isQuake = mode == .quake
        NavigationStack {
            VStack(spacing: 0) {
                Picker("表示モード", selection: $mode) {
                    ForEach(DisasterMapMode.allCases) { m in
                        Text(m.label).tag(m)
                    }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 14)
                .padding(.vertical, 8)

                // ===== Apple MapKit + 気象庁公式 class10s ポリゴン塗り分け =====
                ZStack {
                    Map(position: $cameraPosition) {
                        // 全153区域ポリゴン（警戒レベル or 観測震度で色分け）
                        ForEach(polygons) { poly in
                            let fillCol = polygonFillColor(poly: poly, isQuake: isQuake)
                            let strokeCol = (!isQuake && poly.code == selectedClass10)
                                ? Color.cyan
                                : (isQuake ? Color(red: 0.28, green: 0.34, blue: 0.42) : Color(red: 0.20, green: 0.25, blue: 0.33))
                            let strokeW: CGFloat = (!isQuake && poly.code == selectedClass10) ? 2.5 : 0.8
                            ForEach(Array(poly.rings.enumerated()), id: \.offset) { _, ring in
                                MapPolygon(coordinates: ring.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lon) })
                                    .foregroundStyle(fillCol)
                                    .stroke(strokeCol, lineWidth: strokeW)
                            }
                        }

                        // 地震モード：EQMonitor風の赤い「×」震源マーカー
                        if isQuake, let q = selectedQuake, let lat = q.lat, let lon = q.lon {
                            let coord = CLLocationCoordinate2D(latitude: lat, longitude: lon)
                            MapCircle(center: coord, radius: 55_000)
                                .foregroundStyle(eqIntensityColor(q.maxIntensity).opacity(0.18))
                                .stroke(eqIntensityColor(q.maxIntensity).opacity(0.7), lineWidth: 1.5)
                            Annotation("", coordinate: coord) {
                                ZStack {
                                    Image(systemName: "xmark")
                                        .font(.system(size: 20, weight: .black))
                                        .foregroundStyle(.white)
                                        .scaleEffect(1.22)
                                    Image(systemName: "xmark")
                                        .font(.system(size: 18, weight: .heavy))
                                        .foregroundStyle(Color(red: 1.0, green: 0.16, blue: 0.0))
                                }
                            }
                        }
                    }
                    .mapStyle(.standard(elevation: .flat, pointsOfInterest: .excludingAll))
                    .preferredColorScheme(isQuake ? .dark : .light)
                    .frame(height: 320)
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))

                    if polyLoading {
                        HStack(spacing: 8) {
                            ProgressView().tint(.white)
                            Text("気象庁ポリゴン地図を読み込み中…")
                                .font(.caption.weight(.medium))
                                .foregroundStyle(.white)
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(RoundedRectangle(cornerRadius: 10).fill(.black.opacity(0.7)))
                    }

                    // 凡例（右下）
                    VStack {
                        Spacer()
                        HStack {
                            Spacer()
                            if isQuake {
                                eqLegendView
                            } else {
                                jmaWarningLegendView
                            }
                        }
                        .padding(8)
                    }
                }
                .padding(.horizontal, 12)

                // ===== 下部パネル =====
                ScrollView {
                    LazyVStack(spacing: 8) {
                        if isQuake {
                            if let q = selectedQuake {
                                eqSelectedSummaryCard(q)
                            }

                            if let prefs = quakeDetail?.prefIntensities, !prefs.isEmpty {
                                HStack {
                                    Text("各地の震度（気象庁詳細）")
                                        .font(.caption.weight(.bold))
                                        .foregroundStyle(.secondary)
                                    Spacer()
                                }
                                .padding(.top, 4)

                                ForEach(prefs.prefix(6)) { p in
                                    HStack(alignment: .top, spacing: 10) {
                                        eqIntensityBox(p.maxInt, size: 34)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(p.prefName).font(.subheadline.weight(.bold))
                                            Text(p.cities.prefix(8).map { "\($0.name)(\(DisasterRepository.formatIntensityLabel($0.maxInt)))" }.joined(separator: "・"))
                                                .font(.caption2)
                                                .foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                    }
                                    .padding(10)
                                    .background(RoundedRectangle(cornerRadius: 12).fill(Color.secondary.opacity(0.12)))
                                }
                            }

                            HStack {
                                Text("直近の地震履歴")
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(.secondary)
                                Spacer()
                            }
                            .padding(.top, 4)

                            ForEach(bundle.quakes) { q in
                                let isSel = q.id == selectedQuake?.id
                                Button {
                                    focusQuake(q)
                                } label: {
                                    HStack(spacing: 10) {
                                        eqIntensityBox(q.maxIntensity, size: 40)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(q.epicenter)
                                                .font(.subheadline.weight(.bold))
                                                .foregroundStyle(.primary)
                                                .lineLimit(1)
                                            HStack(spacing: 8) {
                                                Text(q.timeText).lineLimit(1).fixedSize()
                                                Text("M\(q.magnitude)").foregroundStyle(.cyan).fontWeight(.bold).lineLimit(1).fixedSize()
                                                if let d = q.depthKm {
                                                    Text("深さ\(d)km").lineLimit(1).fixedSize()
                                                }
                                            }
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                    }
                                    .padding(10)
                                    .background(
                                        RoundedRectangle(cornerRadius: 12)
                                            .fill(isSel ? Color.accentColor.opacity(0.16) : Color.secondary.opacity(0.10))
                                            .overlay(
                                                RoundedRectangle(cornerRadius: 12)
                                                    .stroke(isSel ? eqIntensityColor(q.maxIntensity) : .clear, lineWidth: 1.5)
                                            )
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        } else {
                            if bundle.warnings.isEmpty {
                                Text("現在、全国に発表中の警報・注意報はありません")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                    .padding(.vertical, 32)
                            } else {
                                ForEach(bundle.warnings) { w in
                                    let isSel = selectedClass10 != nil && w.class10Codes.contains(selectedClass10!)
                                    Button {
                                        focusWarning(w)
                                    } label: {
                                        HStack(spacing: 10) {
                                            RoundedRectangle(cornerRadius: 3)
                                                .fill(jmaWarningColor(w.maxLevel))
                                                .overlay(RoundedRectangle(cornerRadius: 3).stroke(Color.gray, lineWidth: 0.6))
                                                .frame(width: 14, height: 14)
                                            VStack(alignment: .leading, spacing: 5) {
                                                Text(w.areaName)
                                                    .font(.subheadline.weight(.bold))
                                                    .foregroundStyle(.primary)
                                                ScrollView(.horizontal, showsIndicators: false) {
                                                    HStack(spacing: 5) {
                                                        ForEach(w.alerts) { a in
                                                            Text(a.name)
                                                                .font(.caption2.weight(.bold))
                                                                .foregroundStyle(a.level == 2 ? Color.black : Color.white)
                                                                .lineLimit(1)
                                                                .fixedSize()
                                                                .padding(.horizontal, 7)
                                                                .padding(.vertical, 3)
                                                                .background(RoundedRectangle(cornerRadius: 6).fill(jmaWarningColor(a.level)))
                                                        }
                                                    }
                                                }
                                            }
                                            Spacer()
                                        }
                                        .padding(12)
                                        .background(
                                            RoundedRectangle(cornerRadius: 12)
                                                .fill(isSel ? Color.accentColor.opacity(0.14) : Color.secondary.opacity(0.08))
                                                .overlay(
                                                    RoundedRectangle(cornerRadius: 12)
                                                        .stroke(isSel ? jmaWarningColor(w.maxLevel) : .clear, lineWidth: 1.5)
                                                )
                                        )
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }
                    .padding(12)
                }
            }
            .navigationTitle(isQuake ? "地震情報マップ" : "気象警報・注意報マップ")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if showCloseButton {
                    ToolbarItem(placement: .topBarLeading) {
                        Button("閉じる") { dismiss() }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(isQuake ? "Yahoo! ↗" : "気象庁 ↗") {
                        let urlStr = isQuake ? DisasterRepository.yahooQuakeURL : DisasterRepository.jmaWarnMapURL
                        if let u = URL(string: urlStr) { openURL(u) }
                    }
                    .font(.caption.weight(.bold))
                }
            }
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
            .onChange(of: mode) { _, newMode in
                externalMode?.wrappedValue = newMode
                if newMode == .quake, let q = selectedQuake, let lat = q.lat, let lon = q.lon {
                    withAnimation(.easeInOut(duration: 0.45)) {
                        cameraPosition = .region(MKCoordinateRegion(
                            center: CLLocationCoordinate2D(latitude: lat, longitude: lon),
                            span: MKCoordinateSpan(latitudeDelta: 5.5, longitudeDelta: 5.5)
                        ))
                    }
                } else {
                    withAnimation(.easeInOut(duration: 0.45)) {
                        cameraPosition = .region(MKCoordinateRegion(
                            center: CLLocationCoordinate2D(latitude: 36.8, longitude: 138.0),
                            span: MKCoordinateSpan(latitudeDelta: 13.5, longitudeDelta: 13.5)
                        ))
                    }
                }
            }
        }
        .preferredColorScheme(isQuake ? .dark : nil)
    }

    private func polygonFillColor(poly: JmaRegionPoly, isQuake: Bool) -> Color {
        if isQuake {
            if let inten = quakeDetail?.areaIntensities[poly.code] {
                return eqIntensityColor(inten).opacity(0.82)
            }
            return Color(red: 0.12, green: 0.16, blue: 0.23).opacity(0.62)
        } else {
            if let cw = bundle.warningsByClass10[poly.code] {
                return jmaWarningColor(cw.maxLevel).opacity(0.84)
            }
            return Color(red: 0.78, green: 0.81, blue: 0.84).opacity(0.68)
        }
    }

    @ViewBuilder
    private func eqSelectedSummaryCard(_ q: QuakeItem) -> some View {
        let c = eqIntensityColor(q.maxIntensity)
        let tsunami = quakeDetail?.tsunamiText
        let tsunamiSafe = tsunami?.contains("心配はありません") == true
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 12) {
                eqIntensityBox(q.maxIntensity, size: 52)
                VStack(alignment: .leading, spacing: 3) {
                    Text(q.epicenter).font(.headline)
                    HStack(spacing: 10) {
                        Text(q.timeText).lineLimit(1).fixedSize()
                        Text("M\(q.magnitude)").foregroundStyle(.cyan).fontWeight(.bold).lineLimit(1).fixedSize()
                        if let d = q.depthKm {
                            Text("深さ約\(d)km").lineLimit(1).fixedSize()
                        }
                    }
                    .font(.caption)
                    .foregroundStyle(.secondary)
                }
                Spacer()
            }
            if detailLoading {
                Text("各地の震度詳細を取得中…").font(.caption2).foregroundStyle(.secondary)
            } else if let tsunami {
                Text(tsunami)
                    .font(.caption.weight(.bold))
                    .foregroundStyle(tsunamiSafe ? Color.mint : Color.red)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: 8).fill((tsunamiSafe ? Color.teal : Color.red).opacity(0.22)))
            }
        }
        .padding(14)
        .background(
            RoundedRectangle(cornerRadius: 16)
                .fill(Color.secondary.opacity(0.14))
                .overlay(RoundedRectangle(cornerRadius: 16).stroke(c.opacity(0.75), lineWidth: 1.5))
        )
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
                .font(.system(size: size >= 48 ? 19 : 13, weight: .heavy))
                .foregroundStyle(fg)
                .lineLimit(1)
                .fixedSize()
        }
        .frame(width: size, height: size)
        .background(RoundedRectangle(cornerRadius: 10).fill(bg))
    }

    private var jmaWarningLegendView: some View {
        VStack(alignment: .leading, spacing: 2) {
            legendRow(Color(red: 0.05, green: 0.0, blue: 0.05), "レベル5 特別警報")
            legendRow(Color(red: 0.67, green: 0.0, blue: 0.67), "レベル4 危険警報")
            legendRow(Color(red: 1.0, green: 0.16, blue: 0.0), "レベル3 警報")
            legendRow(Color(red: 0.95, green: 0.91, blue: 0.0), "レベル2 注意報")
            legendRow(Color(red: 0.78, green: 0.81, blue: 0.84), "発表なし")
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .background(RoundedRectangle(cornerRadius: 8).fill(.white.opacity(0.92)))
        .shadow(radius: 2)
    }

    private func legendRow(_ color: Color, _ label: String) -> some View {
        HStack(spacing: 5) {
            Rectangle()
                .fill(color)
                .overlay(Rectangle().stroke(Color.gray, lineWidth: 0.5))
                .frame(width: 10, height: 10)
            Text(label)
                .font(.system(size: 9, weight: .medium))
                .foregroundStyle(.black)
                .lineLimit(1)
                .fixedSize()
        }
    }

    private var eqLegendView: some View {
        HStack(spacing: 2) {
            ForEach(["1", "2", "3", "4", "5弱", "5強", "6弱", "6強", "7"], id: \.self) { s in
                Text(s)
                    .font(.system(size: 8, weight: .bold))
                    .foregroundStyle((s == "4" || s == "5弱") ? .black : .white)
                    .padding(.horizontal, 4)
                    .padding(.vertical, 2)
                    .background(RoundedRectangle(cornerRadius: 3).fill(eqIntensityColor(s)))
            }
        }
        .padding(.horizontal, 6)
        .padding(.vertical, 4)
        .background(RoundedRectangle(cornerRadius: 8).fill(Color.black.opacity(0.82)))
    }

    private func focusQuake(_ q: QuakeItem) {
        selectedQuakeID = q.id
        guard let lat = q.lat, let lon = q.lon else { return }
        withAnimation(.easeInOut(duration: 0.45)) {
            cameraPosition = .region(MKCoordinateRegion(
                center: CLLocationCoordinate2D(latitude: lat, longitude: lon),
                span: MKCoordinateSpan(latitudeDelta: 5.0, longitudeDelta: 5.0)
            ))
        }
    }

    private func focusWarning(_ w: PrefWarning) {
        let code = w.class10Codes.first
        selectedClass10 = code
        if let code, let poly = polygons.first(where: { $0.code == code }) {
            withAnimation(.easeInOut(duration: 0.45)) {
                cameraPosition = .region(MKCoordinateRegion(
                    center: CLLocationCoordinate2D(latitude: poly.centerLat, longitude: poly.centerLon),
                    span: MKCoordinateSpan(latitudeDelta: 4.5, longitudeDelta: 4.5)
                ))
            }
        } else if let lat = w.lat, let lon = w.lon {
            withAnimation(.easeInOut(duration: 0.45)) {
                cameraPosition = .region(MKCoordinateRegion(
                    center: CLLocationCoordinate2D(latitude: lat, longitude: lon),
                    span: MKCoordinateSpan(latitudeDelta: 5.0, longitudeDelta: 5.0)
                ))
            }
        }
    }

    private func jmaWarningColor(_ level: Int) -> Color {
        switch level {
        case 5...: return Color(red: 0.05, green: 0.0, blue: 0.05)
        case 4: return Color(red: 0.67, green: 0.0, blue: 0.67)
        case 3: return Color(red: 1.0, green: 0.16, blue: 0.0)
        case 2: return Color(red: 0.95, green: 0.91, blue: 0.0)
        default: return Color(red: 0.78, green: 0.81, blue: 0.84)
        }
    }

    private func eqIntensityColor(_ raw: String) -> Color {
        switch DisasterRepository.formatIntensityLabel(raw) {
        case "7": return Color(red: 0.71, green: 0.0, blue: 0.41)
        case "6強": return Color(red: 0.65, green: 0.0, blue: 0.13)
        case "6弱": return Color(red: 1.0, green: 0.16, blue: 0.0)
        case "5強": return Color(red: 1.0, green: 0.60, blue: 0.0)
        case "5弱": return Color(red: 1.0, green: 0.90, blue: 0.0)
        case "4": return Color(red: 0.98, green: 0.90, blue: 0.59)
        case "3": return Color(red: 0.0, green: 0.25, blue: 1.0)
        case "2": return Color(red: 0.0, green: 0.67, blue: 1.0)
        case "1": return Color(red: 0.29, green: 0.45, blue: 0.60)
        default: return Color(red: 0.20, green: 0.25, blue: 0.33)
        }
    }
}
