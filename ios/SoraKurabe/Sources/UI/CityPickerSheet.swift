import SwiftUI

public struct CityPickerSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Bindable var vm: WeatherViewModel

    @State private var query: String = ""
    private var table: [String: Municipality] { Municipalities.shared.load() }

    private var searchResults: [Municipality] {
        Municipalities.search(table: table, query: query, limit: 50)
    }

    public var body: some View {
        NavigationStack {
            List {
                if !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Section("全国の市区町村（\(searchResults.count)件）") {
                        if searchResults.isEmpty {
                            Text("該当する市区町村が見つかりません（漢字で入力してください）")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        } else {
                            ForEach(searchResults) { m in
                                Button {
                                    vm.addPlace(m)
                                    dismiss()
                                } label: {
                                    HStack {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(m.name)
                                                .foregroundStyle(.primary)
                                            Text(m.prefName)
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                        Image(systemName: "plus.circle")
                                            .foregroundStyle(.tint)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Section("現在地") {
                        Button {
                            vm.selectCity(HERE_ID)
                            dismiss()
                        } label: {
                            HStack {
                                Label("現在地を使う（GPS）", systemImage: "location.fill")
                                Spacer()
                                if vm.isHere {
                                    Image(systemName: "checkmark")
                                        .foregroundStyle(.tint)
                                }
                            }
                        }
                    }

                    if !vm.places.isEmpty {
                        Section("登録した地域") {
                            ForEach(vm.places) { place in
                                Button {
                                    vm.selectCity(place.id)
                                    dismiss()
                                } label: {
                                    HStack {
                                        Text(place.name)
                                            .foregroundStyle(.primary)
                                        Spacer()
                                        if vm.city.id == place.id {
                                            Image(systemName: "checkmark")
                                                .foregroundStyle(.tint)
                                        }
                                    }
                                }
                            }
                            .onDelete { offsets in
                                for idx in offsets {
                                    vm.removePlace(id: vm.places[idx].id)
                                }
                            }
                        }
                    }

                    Section("主要都市") {
                        ForEach(DEFAULT_CITIES) { c in
                            Button {
                                vm.selectCity(c.id)
                                dismiss()
                            } label: {
                                HStack {
                                    Text(c.name)
                                        .foregroundStyle(.primary)
                                    Spacer()
                                    if vm.city.id == c.id {
                                        Image(systemName: "checkmark")
                                            .foregroundStyle(.tint)
                                    }
                                }
                            }
                        }
                    }

                    Section("通知設定") {
                        Toggle(isOn: Binding(
                            get: { vm.rainNotifyOn },
                            set: { vm.setRainNotify($0) }
                        )) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("雨の降り出し通知")
                                Text("30分以内に雨が降りそうなときにお知らせ")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
            .navigationTitle("地域を選択")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "市区町村名で検索（例: 渋谷区, 那覇）")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("閉じる") { dismiss() }
                }
            }
        }
    }
}
