import SwiftUI

@main
struct SoraKurabeApp: App {
    @Environment(\.scenePhase) private var scenePhase
    @State private var vm = WeatherViewModel()
    @State private var showCitySheet = false
    @State private var disasterTabMode: DisasterMapMode = .quake
    @State private var disasterMapMode: DisasterMapMode? = nil
    @AppStorage("onboarding_done_v1") private var onboardingDone = false
    @State private var showOnboarding = false

    init() {
        RainAlertManager.shared.registerBackgroundTask()
    }

    var body: some Scene {
        WindowGroup {
            ZStack {
                WeatherSkyBackground(weatherText: vm.primaryWeatherText)

                TabView(selection: Binding(
                    get: { vm.tab },
                    set: { vm.selectTab($0) }
                )) {
                    Tab(AppTab.today.label, systemImage: AppTab.today.systemImage, value: AppTab.today) {
                        NavigationStack {
                            TodayView(
                                vm: vm,
                                onOpenCityPicker: { showCitySheet = true },
                                onOpenRadar: { vm.selectTab(.radar) },
                                onOpenDisasterMap: { mode in
                                    disasterTabMode = mode
                                    vm.selectTab(.disaster)
                                },
                                onOpenOnboarding: { showOnboarding = true }
                            )
                            .scrollContentBackground(.hidden)
                            .background(.clear)
                        }
                    }

                    Tab(AppTab.radar.label, systemImage: AppTab.radar.systemImage, value: AppTab.radar) {
                        NavigationStack {
                            RadarView(
                                vm: vm,
                                onOpenCityPicker: { showCitySheet = true }
                            )
                        }
                    }

                    Tab(AppTab.disaster.label, systemImage: AppTab.disaster.systemImage, value: AppTab.disaster) {
                        DisasterTabView(vm: vm, mode: $disasterTabMode)
                    }

                    Tab(AppTab.news.label, systemImage: AppTab.news.systemImage, value: AppTab.news) {
                        NavigationStack {
                            NewsTabView(vm: vm, onOpenDisasterMap: { mode in
                                disasterTabMode = mode
                                vm.selectTab(.disaster)
                            })
                        }
                        .scrollContentBackground(.hidden)
                    }

                    Tab(AppTab.ai.label, systemImage: AppTab.ai.systemImage, value: AppTab.ai) {
                        NavigationStack {
                            SoraAITabView(vm: vm)
                        }
                        .scrollContentBackground(.hidden)
                    }
                }
                .liquidTabBarMinimizeOnScroll()
            }
            .sheet(isPresented: $showCitySheet) {
                CityPickerSheet(vm: vm)
            }
            .fullScreenCover(item: $disasterMapMode) { mode in
                if let bundle = vm.disaster.data {
                    DisasterMapView(
                        bundle: bundle,
                        initialMode: mode,
                        city: vm.city,
                        cityAlerts: vm.extras.data?.alerts ?? [],
                        onRefresh: { vm.loadDisaster(force: true) }
                    )
                }
            }
            .fullScreenCover(isPresented: $showOnboarding) {
                OnboardingView {
                    onboardingDone = true
                    showOnboarding = false
                }
            }
            .onAppear {
                if !onboardingDone {
                    showOnboarding = true
                }
            }
            .alert(
                "お知らせ",
                isPresented: Binding(
                    get: { vm.locError != nil },
                    set: { if !$0 { vm.locError = nil } }
                )
            ) {
                Button("OK") { vm.locError = nil }
            } message: {
                Text(vm.locError ?? "")
            }
            .onChange(of: scenePhase) { _, phase in
                if phase == .active {
                    vm.refreshIfStale()
                } else if phase == .background {
                    RainAlertManager.shared.updateSchedule()
                }
            }
            .task {
                // 表示中は10分ごとに鮮度チェック
                while !Task.isCancelled {
                    try? await Task.sleep(for: .seconds(600))
                    vm.refreshIfStale()
                }
            }
        }
    }
}
