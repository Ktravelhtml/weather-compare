import SwiftUI

// MARK: - Semantic Weather Colors

public enum SoraColors {
    public static func source(_ s: WeatherSource, scheme: ColorScheme) -> Color {
        switch s {
        case .weathernews:
            return scheme == .dark ? Color(hex: 0x4CC3F5) : Color(hex: 0x0091D5)
        case .yahoo:
            return scheme == .dark ? Color(hex: 0xFF6B81) : Color(hex: 0xE5002D)
        case .tenki:
            return scheme == .dark ? Color(hex: 0xFFB547) : Color(hex: 0xE08600)
        case .ai:
            return scheme == .dark ? Color(hex: 0xA78BFA) : Color(hex: 0x7C3AED)
        }
    }

    public static func high(scheme: ColorScheme) -> Color {
        scheme == .dark ? Color(hex: 0xFF8A80) : Color(hex: 0xD93A3A)
    }

    public static func low(scheme: ColorScheme) -> Color {
        scheme == .dark ? Color(hex: 0x8AB4FF) : Color(hex: 0x2F6FE4)
    }

    public static func rain(scheme: ColorScheme) -> Color {
        scheme == .dark ? Color(hex: 0x6CB4FF) : Color(hex: 0x1E7BE6)
    }

    public static func saturday(scheme: ColorScheme) -> Color {
        scheme == .dark ? Color(hex: 0x8AB4FF) : Color(hex: 0x2F6FE4)
    }

    public static func sunday(scheme: ColorScheme) -> Color {
        scheme == .dark ? Color(hex: 0xFF8A80) : Color(hex: 0xD93A3A)
    }

    public static func rainLevel(_ level: RainLevel) -> Color {
        Color(hex: level.rgb)
    }
}

public extension Color {
    init(hex: UInt32, alpha: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: alpha)
    }
}

// MARK: - iOS 26 Liquid Glass Modifiers (with graceful iOS 18 fallback)

public struct LiquidGlassCardModifier: ViewModifier {
    let cornerRadius: CGFloat
    let tint: Color?
    let interactive: Bool

    public func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        if #available(iOS 26.0, *) {
            content
                .glassEffect(resolvedGlass(), in: shape)
        } else {
            content
                .background {
                    shape
                        .fill(.ultraThinMaterial)
                        .overlay {
                            if let tint {
                                shape.fill(tint.opacity(0.14))
                            }
                        }
                        .overlay {
                            shape.strokeBorder(
                                LinearGradient(
                                    colors: [.white.opacity(0.45), .white.opacity(0.08)],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                ),
                                lineWidth: 0.8
                            )
                        }
                }
                .shadow(color: .black.opacity(0.10), radius: 14, x: 0, y: 6)
        }
    }

    @available(iOS 26.0, *)
    private func resolvedGlass() -> Glass {
        var g: Glass = .regular
        if let tint {
            g = g.tint(tint.opacity(0.28))
        }
        if interactive {
            g = g.interactive()
        }
        return g
    }
}

public struct LiquidGlassCapsuleModifier: ViewModifier {
    let tint: Color?
    let interactive: Bool

    public func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            content
                .glassEffect(resolvedGlass(), in: Capsule())
        } else {
            content
                .background {
                    Capsule()
                        .fill(.ultraThinMaterial)
                        .overlay {
                            if let tint {
                                Capsule().fill(tint.opacity(0.20))
                            }
                        }
                        .overlay {
                            Capsule().strokeBorder(.white.opacity(0.35), lineWidth: 0.7)
                        }
                }
        }
    }

    @available(iOS 26.0, *)
    private func resolvedGlass() -> Glass {
        var g: Glass = .regular
        if let tint {
            g = g.tint(tint.opacity(0.32))
        }
        if interactive {
            g = g.interactive()
        }
        return g
    }
}

/// iOS 26 `GlassEffectContainer` ラッパー（近接するガラス要素の融合・モーフィングを有効化）
public struct LiquidGlassGroup<Content: View>: View {
    let spacing: CGFloat
    @ViewBuilder let content: () -> Content

    public init(spacing: CGFloat = 12, @ViewBuilder content: @escaping () -> Content) {
        self.spacing = spacing
        self.content = content
    }

    public var body: some View {
        if #available(iOS 26.0, *) {
            GlassEffectContainer(spacing: spacing) {
                content()
            }
        } else {
            content()
        }
    }
}

public extension View {
    func liquidGlassCard(cornerRadius: CGFloat = 24, tint: Color? = nil, interactive: Bool = false) -> some View {
        modifier(LiquidGlassCardModifier(cornerRadius: cornerRadius, tint: tint, interactive: interactive))
    }

    func liquidGlassCapsule(tint: Color? = nil, interactive: Bool = true) -> some View {
        modifier(LiquidGlassCapsuleModifier(tint: tint, interactive: interactive))
    }

    @ViewBuilder
    func liquidGlassMorph<ID: Hashable & Sendable>(id: ID, in namespace: Namespace.ID) -> some View {
        if #available(iOS 26.0, *) {
            self.glassEffectID(id, in: namespace)
        } else {
            self
        }
    }

    @ViewBuilder
    func liquidGlassButton(prominent: Bool = false) -> some View {
        if #available(iOS 26.0, *) {
            if prominent {
                self.buttonStyle(.glassProminent)
            } else {
                self.buttonStyle(.glass)
            }
        } else {
            if prominent {
                self.buttonStyle(.borderedProminent)
            } else {
                self.buttonStyle(.bordered)
            }
        }
    }

    @ViewBuilder
    func liquidTabBarMinimizeOnScroll() -> some View {
        if #available(iOS 26.0, *) {
            self.tabBarMinimizeBehavior(.onScrollDown)
        } else {
            self
        }
    }
}

/// サイトを示すカラードット
public struct SourceDot: View {
    @Environment(\.colorScheme) private var scheme
    let source: WeatherSource
    var size: CGFloat = 9

    public var body: some View {
        Circle()
            .fill(SoraColors.source(source, scheme: scheme))
            .frame(width: size, height: size)
    }
}

public struct SourcePill: View {
    @Environment(\.colorScheme) private var scheme
    let source: WeatherSource
    var compact: Bool = false

    public var body: some View {
        HStack(spacing: 5) {
            SourceDot(source: source, size: 7)
            Text(compact ? source.shortLabel : source.label)
                .font(.caption.weight(.semibold))
        }
        .foregroundStyle(SoraColors.source(source, scheme: scheme))
        .padding(.horizontal, 9)
        .padding(.vertical, 4)
        .background(
            Capsule().fill(SoraColors.source(source, scheme: scheme).opacity(scheme == .dark ? 0.18 : 0.12))
        )
    }
}
