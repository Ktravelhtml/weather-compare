import MapKit
import SwiftUI

public enum DisasterMapMode: String, CaseIterable, Identifiable, Sendable {
    case quake
    case warning

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .quake: return "地震マップ"
        case .warning: return "全国の警報マップ"
        }
    }
}

public struct DisasterMapView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL

    let bundle: DisasterBundle
    let city: City
    @State private var mode: DisasterMapMode
    @State private var selectedQuakeID: String?
    @State private var selectedWarningID: String?
    @State private var cameraPosition: MapCameraPosition

    public init(bundle: DisasterBundle, initialMode: DisasterMapMode, city: City) {
        self.bundle = bundle
        self.city = city
        self._mode = State(initialValue: initialMode)
        let firstQuake = bundle.quakes.first { $0.lat != nil && $0.lon != nil }
        self._selectedQuakeID = State(initialValue: firstQuake?.id ?? bundle.quakes.first?.id)
        self._selectedWarningID = State(initialValue: bundle.warnings.first?.id)

        if initialMode == .quake, let q = firstQuake, let lat = q.lat, let lon = q.lon {
            self._cameraPosition = State(initialValue: .region(MKCoordinateRegion(
                center: CLLocationCoordinate2D(latitude: lat, longitude: lon),
                span: MKCoordinateSpan(latitudeDelta: 6.5, longitudeDelta: 6.5)
            )))
        } else {
            self._cameraPosition = State(initialValue: .region(MKCoordinateRegion(
                center: CLLocationCoordinate2D(latitude: 36.2, longitude: 137.5),
                span: MKCoordinateSpan(latitudeDelta: 14.0, longitudeDelta: 14.0)
            )))
        }
    }

    private var selectedQuake: QuakeItem? {
        bundle.quakes.first { $0.id == selectedQuakeID } ?? bundle.quakes.first
    }

    private var selectedWarning: PrefWarning? {
        bundle.warnings.first { $0.id == selectedWarningID }
    }

    public var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Picker("表示モード", selection: $mode) {
                    ForEach(DisasterMapMode.allCases) { m in
                        Text(m.label).tag(m)
                    }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.vertical, 10)

                // インタラクティブ Apple マップ
                Map(position: $cameraPosition) {
                    if mode == .quake {
                        if let sel = selectedQuake, let lat = sel.lat, let lon = sel.lon {
                            let center = CLLocationCoordinate2D(latitude: lat, longitude: lon)
                            let baseRadius = intensityRadiusMeters(sel.maxIntensity)
                            MapCircle(center: center, radius: baseRadius)
                                .foregroundStyle(intensityColor(sel.maxIntensity).opacity(0.18))
                                .stroke(intensityColor(sel.maxIntensity).opacity(0.65), lineWidth: 1.5)
                            MapCircle(center: center, radius: baseRadius * 0.45)
                                .foregroundStyle(intensityColor(sel.maxIntensity).opacity(0.28))
                                .stroke(intensityColor(sel.maxIntensity), lineWidth: 2)
                        }

                        ForEach(bundle.quakes.filter { $0.lat != nil && $0.lon != nil }) { q in
                            let coord = CLLocationCoordinate2D(latitude: q.lat!, longitude: q.lon!)
                            let isSel = q.id == selectedQuake?.id
                            Annotation(q.epicenter, coordinate: coord) {
                                Button {
                                    focusQuake(q)
                                } label: {
                                    ZStack {
                                        Circle()
                                            .fill(intensityColor(q.maxIntensity))
                                            .frame(width: isSel ? 34 : 24, height: isSel ? 34 : 24)
                                            .overlay(Circle().stroke(.white, lineWidth: isSel ? 2.5 : 1.5))
                                            .shadow(radius: 3)
                                        Text(q.maxIntensity)
                                            .font(.system(size: isSel ? 12 : 10, weight: .bold))
                                            .foregroundStyle(.white)
                                    }
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    } else {
                        ForEach(bundle.warnings.filter { $0.lat != nil && $0.lon != nil }) { w in
                            let coord = CLLocationCoordinate2D(latitude: w.lat!, longitude: w.lon!)
                            let isSel = w.id == selectedWarning?.id
                            Annotation(w.areaName, coordinate: coord) {
                                Button {
                                    focusWarning(w)
                                } label: {
                                    HStack(spacing: 3) {
                                        Circle()
                                            .fill(warningLevelColor(w.maxLevel))
                                            .frame(width: 8, height: 8)
                                        Text("\(w.areaName.prefix(3)) \(w.alerts.count)")
                                            .font(.system(size: 10, weight: .bold))
                                            .foregroundStyle(.white)
                                    }
                                    .padding(.horizontal, 7)
                                    .padding(.vertical, 4)
                                    .background(
                                        Capsule()
                                            .fill(warningLevelColor(w.maxLevel).opacity(isSel ? 1.0 : 0.88))
                                            .overlay(Capsule().stroke(.white, lineWidth: isSel ? 2 : 1))
                                    )
                                    .shadow(radius: 2)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
                .mapStyle(.standard(elevation: .realistic))
                .frame(height: 310)
                .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                .padding(.horizontal, 14)

                // 選択中アイテムのリスト
                ScrollView {
                    LazyVStack(spacing: 8) {
                        if mode == .quake {
                            if bundle.quakes.isEmpty {
                                Text("最近の地震情報はありません")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                    .padding(.vertical, 32)
                            } else {
                                ForEach(bundle.quakes) { q in
                                    let isSel = q.id == selectedQuake?.id
                                    Button {
                                        focusQuake(q)
                                    } label: {
                                        HStack(spacing: 10) {
                                            Text("震度\(q.maxIntensity)")
                                                .font(.caption2.weight(.bold))
                                                .foregroundStyle(.white)
                                                .padding(.horizontal, 8)
                                                .padding(.vertical, 4)
                                                .background(RoundedRectangle(cornerRadius: 8).fill(intensityColor(q.maxIntensity)))

                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(q.epicenter)
                                                    .font(.subheadline.weight(.semibold))
                                                    .foregroundStyle(.primary)
                                                let depthStr = q.depthKm.map { " · 深さ約\($0)km" } ?? ""
                                                Text("\(q.timeText) · M\(q.magnitude)\(depthStr)")
                                                    .font(.caption2)
                                                    .foregroundStyle(.secondary)
                                            }
                                            Spacer()
                                            if q.lat != nil {
                                                Image(systemName: "scope")
                                                    .font(.caption)
                                                    .foregroundStyle(isSel ? Color.accentColor : .secondary)
                                            }
                                        }
                                        .padding(12)
                                        .background(
                                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                                .fill(isSel ? Color.accentColor.opacity(0.12) : Color.secondary.opacity(0.08))
                                                .overlay(
                                                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                                                        .stroke(isSel ? Color.accentColor.opacity(0.5) : .clear, lineWidth: 1.5)
                                                )
                                        )
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        } else {
                            if bundle.warnings.isEmpty {
                                VStack(spacing: 8) {
                                    Image(systemName: "checkmark.shield.fill")
                                        .font(.largeTitle)
                                        .foregroundStyle(.green)
                                    Text("現在、全国に発表中の警報・注意報はありません")
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                }
                                .padding(.vertical, 36)
                            } else {
                                ForEach(bundle.warnings) { w in
                                    let isSel = w.id == selectedWarning?.id
                                    Button {
                                        focusWarning(w)
                                    } label: {
                                        VStack(alignment: .leading, spacing: 6) {
                                            HStack {
                                                Text(w.areaName)
                                                    .font(.subheadline.weight(.bold))
                                                    .foregroundStyle(.primary)
                                                Spacer()
                                                Text("\(w.alerts.count)件")
                                                    .font(.caption2.weight(.semibold))
                                                    .foregroundStyle(.secondary)
                                            }
                                            ScrollView(.horizontal, showsIndicators: false) {
                                                HStack(spacing: 5) {
                                                    ForEach(w.alerts) { a in
                                                        Text(a.name)
                                                            .font(.caption2.weight(.bold))
                                                            .foregroundStyle(.white)
                                                            .padding(.horizontal, 7)
                                                            .padding(.vertical, 3)
                                                            .background(Capsule().fill(warningLevelColor(a.level)))
                                                    }
                                                }
                                            }
                                        }
                                        .padding(12)
                                        .background(
                                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                                .fill(isSel ? Color.accentColor.opacity(0.12) : Color.secondary.opacity(0.08))
                                                .overlay(
                                                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                                                        .stroke(isSel ? Color.accentColor.opacity(0.5) : .clear, lineWidth: 1.5)
                                                )
                                        )
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 12)
                }
            }
            .navigationTitle(mode == .quake ? "地震・震源マップ" : "全国の警報・注意報マップ")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("閉じる") { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        let urlStr = mode == .quake ? DisasterRepository.yahooQuakeURL : DisasterRepository.yahooWarnURL
                        if let u = URL(string: urlStr) { openURL(u) }
                    } label: {
                        Label("Yahoo! ↗", systemImage: "safari")
                            .font(.caption.weight(.semibold))
                    }
                }
            }
            .onChange(of: mode) { _, newMode in
                if newMode == .quake, let q = selectedQuake, let lat = q.lat, let lon = q.lon {
                    withAnimation(.easeInOut(duration: 0.45)) {
                        cameraPosition = .region(MKCoordinateRegion(
                            center: CLLocationCoordinate2D(latitude: lat, longitude: lon),
                            span: MKCoordinateSpan(latitudeDelta: 6.5, longitudeDelta: 6.5)
                        ))
                    }
                } else {
                    withAnimation(.easeInOut(duration: 0.45)) {
                        cameraPosition = .region(MKCoordinateRegion(
                            center: CLLocationCoordinate2D(latitude: 36.2, longitude: 137.5),
                            span: MKCoordinateSpan(latitudeDelta: 14.0, longitudeDelta: 14.0)
                        ))
                    }
                }
            }
        }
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
        selectedWarningID = w.id
        guard let lat = w.lat, let lon = w.lon else { return }
        withAnimation(.easeInOut(duration: 0.45)) {
            cameraPosition = .region(MKCoordinateRegion(
                center: CLLocationCoordinate2D(latitude: lat, longitude: lon),
                span: MKCoordinateSpan(latitudeDelta: 5.5, longitudeDelta: 5.5)
            ))
        }
    }

    private func intensityColor(_ s: String) -> Color {
        if s.hasPrefix("7") || s.hasPrefix("6") { return Color(red: 0.58, green: 0.0, blue: 0.83) }
        if s.hasPrefix("5") { return Color(red: 0.86, green: 0.15, blue: 0.15) }
        if s.hasPrefix("4") { return Color(red: 0.92, green: 0.35, blue: 0.05) }
        if s.hasPrefix("3") { return Color(red: 0.85, green: 0.47, blue: 0.02) }
        return Color(red: 0.15, green: 0.39, blue: 0.92)
    }

    private func intensityRadiusMeters(_ s: String) -> CLLocationDistance {
        if s.hasPrefix("7") || s.hasPrefix("6") { return 240_000 }
        if s.hasPrefix("5") { return 180_000 }
        if s.hasPrefix("4") { return 130_000 }
        if s.hasPrefix("3") { return 90_000 }
        return 55_000
    }

    private func warningLevelColor(_ level: Int) -> Color {
        switch level {
        case 4...: return Color(red: 0.58, green: 0.0, blue: 0.83)
        case 3: return Color(red: 0.86, green: 0.15, blue: 0.15)
        default: return Color(red: 0.85, green: 0.47, blue: 0.02)
        }
    }
}
