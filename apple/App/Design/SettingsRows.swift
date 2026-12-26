// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

// The rows Settings is made of. Every row says what it is, its value, and under it, when the name isn't enough, one short
// line of help. iPhone and iPad draw them as a system form; Apple TV has its own rows, because the system's dim the help
// line on the focused row and open choices on pages that lose the place.

/// One page of settings: a system form on touch, a scrolling column on Apple TV.
struct SettingsPage<Content: View>: View {
    var title: String?
    @ViewBuilder var content: () -> Content

    var body: some View {
        #if os(tvOS)
        ScrollView {
            VStack(alignment: .leading, spacing: 4) {
                if let title {
                    Text(title).look(.rowHeading).padding(.horizontal, TVRow.inset).padding(.bottom, 16)
                        .accessibilityAddTraits(.isHeader)
                }
                content()
            }
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        #else
        SettingsForm(title: title ?? "") { content() }.pageBackground()
        #endif
    }
}

extension EnvironmentValues {
    /// Two pages side by side under one bar: the name stands there, not on each.
    @Entry var nameInBar = false
}

#if os(iOS)
private struct SettingsForm<Content: View>: View {
    let title: String
    @Environment(\.settingsPane) private var pane
    @Environment(\.dynamicTypeSize) private var textSize
    @ViewBuilder var content: () -> Content
    @State private var width = 0.0
    @State private var past = false
    @Environment(\.nameInBar) private var nameInBar
    /// The system cuts a page name after one line. One too wide in large stands small in the bar; one too wide for that, on the page.
    private var wide: Bool { _ = textSize; return width > 0 && LookBars.pageNameWidth(title) > width - 2 * Theme.gutter }
    private var long: Bool { !pane && !nameInBar && wide && LookBars.barNameWidth(title) > width - 144 }

    var body: some View {
        let long = long
        Form {
            if long {
                // As a row its letters would be cut by the row's round corners.
                Section {} header: {
                    Text(title).look(.pageName).foregroundStyle(Theme.text).textCase(nil).accessibilityAddTraits(.isHeader)
                        .fixedSize(horizontal: false, vertical: true).listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 4, trailing: 0))
                }
            }
            Group { content() }.listRowBackground(Theme.surface)
        }
        .scrollContentBackground(.hidden)
        .contentMargins(.top, pane ? 12 : long ? 0 : nil, for: .scrollContent)
        .onGeometryChange(for: Double.self) { $0.size.width } action: { width = $0 }
        .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y + $0.contentInsets.top > 60 } action: { _, now in past = now }
        .settingsTitle(long && !past ? "" : title, inline: wide || nameInBar)
    }
}

/// The name of a page opened from Settings, and the way back. Beside the list of groups the page has a line of its own for them:
/// the system's bar would lie under the iPad's tab bar, with the back button out of reach.
private struct SettingsTitle: ViewModifier {
    let title: String, back: Bool, inline: Bool
    @Environment(\.settingsPane) private var pane

    func body(content: Content) -> some View {
        if pane {
            VStack(alignment: .leading, spacing: 0) { PaneTitle(title: title, back: back); content }
                .pageBackground()
                .toolbar(.hidden, for: .navigationBar)
        } else {
            content.navigationTitle(title).navigationBarTitleDisplayMode(inline ? .inline : .automatic)
        }
    }
}

/// `dismiss` is held here and not by the page: one that opens others and holds it is laid out for ever.
private struct PaneTitle: View {
    let title: String, back: Bool
    @Environment(\.isPresented) private var opened
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        HStack(spacing: 4) {
            if opened, back {
                Button { dismiss() } label: {
                    Image(systemName: "chevron.backward").look(.button).foregroundStyle(Theme.text).frame(width: 44, height: 44).contentShape(Circle())
                }
                .buttonStyle(.plain).hoverEffect(.highlight).accessibilityLabel(tr("Back"))
            }
            Text(title).look(.pageName).accessibilityAddTraits(.isHeader)
        }
        .frame(minHeight: 44)
        .padding(.leading, opened && back ? 20 : 40).padding(.top, 12)
    }
}
#endif

extension View {
    @ViewBuilder func settingsTitle(_ title: String, back: Bool = true, inline: Bool = true) -> some View {
        #if os(iOS)
        modifier(SettingsTitle(title: title, back: back, inline: inline))
        #else
        navigationTitle(title)
        #endif
    }
}

/// A sheet's or page's own list, in the same colors as Settings.
struct LookForm<Content: View>: View {
    @ViewBuilder var content: () -> Content
    var body: some View {
        #if os(iOS)
        Form { Group { content() }.listRowBackground(Theme.surface) }.scrollContentBackground(.hidden).pageBackground()
        #else
        ScrollView { VStack(alignment: .leading, spacing: 4) { content() }.frame(maxWidth: .infinity, alignment: .leading) }
        #endif
    }
}

/// Rows over the page they belong to: a sheet with its own bar on iPhone and iPad, the panel at the side on Apple TV, where
/// Back closes it. Shown with `lookSheet`.
struct LookSheet<Content: View>: View {
    let title: String
    var close: String
    @ViewBuilder var content: () -> Content
    @Environment(\.dismiss) private var dismiss
    init(_ title: String, close: String = tr("Cancel"), @ViewBuilder content: @escaping () -> Content) {
        self.title = title; self.close = close; self.content = content
    }

    var body: some View {
        #if os(tvOS)
        TVPanel(title, width: 860) { content() }
        #else
        NavigationStack {
            LookForm { content() }
                .navigationTitle(title).navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: close == "Done" ? .confirmationAction : .cancellationAction) { Button(close) { dismiss() } } }
        }
        .environment(\.settingsPane, false)
        #endif
    }
}

/// A line to type in, among the rows.
struct SettingsField: View {
    let title: String
    @Binding var text: String
    var submit: () -> Void = {}
    init(_ title: String, text: Binding<String>, submit: @escaping () -> Void = {}) { self.title = title; _text = text; self.submit = submit }
    var body: some View {
        TextField(title, text: $text).onSubmit(submit)
            #if os(tvOS)
            .padding(.horizontal, TVRow.inset).padding(.vertical, 6)
            #endif
    }
}

extension View {
    @ViewBuilder func lookSheet<Sheet: View>(isPresented: Binding<Bool>, @ViewBuilder content: @escaping () -> Sheet) -> some View {
        #if os(tvOS)
        fullScreenCover(isPresented: isPresented, content: content)
        #else
        sheet(isPresented: isPresented, content: content)
        #endif
    }
    @ViewBuilder func lookSheet<Item: Identifiable, Sheet: View>(item: Binding<Item?>, @ViewBuilder content: @escaping (Item) -> Sheet) -> some View {
        #if os(tvOS)
        fullScreenCover(item: item, content: content)
        #else
        sheet(item: item, content: content)
        #endif
    }
}

#if os(iOS)
extension EnvironmentValues {
    /// A page beside the list of groups writes its own title, level with the list's and in line with its rows.
    @Entry var settingsPane = false
}
#endif

/// Rows that belong together, under a heading where the page has more than one such group.
struct SettingsBlock<Content: View>: View {
    var title: String?
    @ViewBuilder var content: () -> Content
    init(_ title: String? = nil, @ViewBuilder content: @escaping () -> Content) { self.title = title; self.content = content }

    var body: some View {
        #if os(tvOS)
        VStack(alignment: .leading, spacing: 4) {
            if let title {
                Text(title).look(.small, .semibold).foregroundStyle(Theme.muted)
                    .padding(.horizontal, TVRow.inset).padding(.top, 22).padding(.bottom, 4)
                    .accessibilityAddTraits(.isHeader)
            }
            content()
        }
        #else
        if let title {
            Section { content() } header: { Text(title).foregroundStyle(Theme.muted).textCase(nil) }
        } else {
            Section { content() }
        }
        #endif
    }
}

/// A line of plain words among the rows.
struct SettingsNote: View {
    let text: String
    var warning = false
    init(_ text: String, warning: Bool = false) { self.text = text; self.warning = warning }

    var body: some View {
        Text(text)
            #if os(tvOS)
            .look(.small)
            .padding(.horizontal, TVRow.inset).padding(.vertical, 8)
            #else
            .look(.note)
            #endif
            .foregroundStyle(warning ? Theme.warning : Theme.muted)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// A fact, not a control.
struct SettingsFact: View {
    let title: String
    let value: String
    /// Apple TV: takes the focus so a long page of facts can be read down with the remote.
    var reads = false
    init(_ title: String, _ value: String, reads: Bool = false) { self.title = title; self.value = value; self.reads = reads }

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(title)
                #if os(tvOS)
                .look(.body)
                #endif
            Text(value).look(.note).foregroundStyle(Theme.muted)
                .fixedSize(horizontal: false, vertical: true)
        }
        #if os(tvOS)
        .padding(.horizontal, TVRow.inset).padding(.vertical, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .modifier(TVReadable(on: reads))
        #endif
        .accessibilityElement(children: .combine)
    }
}

/// On or off.
struct SettingsToggle: View {
    let title: String
    var note: String?
    @Binding var isOn: Bool
    init(_ title: String, note: String? = nil, isOn: Binding<Bool>) { self.title = title; self.note = note; _isOn = isOn }

    var body: some View {
        #if os(tvOS)
        Button { isOn.toggle() } label: { TVRowLabel(title: title, note: note, trailing: .toggle(isOn)) }
            .buttonStyle(TVRowStyle())
            .accessibilityRepresentation { Toggle(title, isOn: $isOn) }
        #else
        Toggle(isOn: $isOn) { SettingsRowText(title: title, note: note) }
        #endif
    }
}

/// Leads somewhere: a page of its own.
struct SettingsLink<Destination: View>: View {
    let title: String
    var value: String?
    var note: String?
    @ViewBuilder var destination: () -> Destination
    init(_ title: String, value: String? = nil, note: String? = nil, @ViewBuilder destination: @escaping () -> Destination) {
        self.title = title; self.value = value; self.note = note; self.destination = destination
    }

    var body: some View {
        NavigationLink { destination().modifier(MiniPlayerClearance()) } label: {
            #if os(tvOS)
            TVRowLabel(title: title, note: note, trailing: .value(value ?? ""))
            #else
            SettingsRowText(title: title, value: value, note: note)
            #endif
        }
        #if os(tvOS)
        .buttonStyle(TVRowStyle())
        #endif
    }
}

/// Does something when chosen.
struct SettingsButton: View {
    let title: String
    var value: String?
    var note: String?
    var role: ButtonRole?
    /// Apple TV: the row leads to more in the same panel.
    var opens = false
    let action: () -> Void
    init(_ title: String, value: String? = nil, note: String? = nil, role: ButtonRole? = nil, opens: Bool = false, action: @escaping () -> Void) {
        self.title = title; self.value = value; self.note = note; self.role = role; self.opens = opens; self.action = action
    }

    var body: some View {
        #if os(tvOS)
        Button(role: role, action: action) {
            TVRowLabel(title: title, note: note, trailing: opens ? .value(value ?? "") : (value.map { .plain($0) } ?? .none), destructive: role == .destructive)
        }
        .buttonStyle(TVRowStyle())
        #else
        Button(role: role, action: action) {
            SettingsRowText(title: title, value: value, note: note)
                .foregroundStyle(role == .destructive ? Color.red : Color.primary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
        }
        #endif
    }
}

/// One of several. iPhone and iPad open the system's menu, or its page of choices where a menu would run off the screen.
/// Apple TV opens a panel beside the page, with the current choice in view.
struct SettingsChoice<Value: Hashable>: View {
    let title: String
    var note: String?
    @Binding var selection: Value
    let options: [(Value, String)]
    /// A line under an option whose name isn't enough.
    var optionNote: (Value) -> String?
    #if os(tvOS)
    @State private var choosing = false
    #endif

    init(_ title: String, note: String? = nil, selection: Binding<Value>, options: [(Value, String)],
         optionNote: @escaping (Value) -> String? = { _ in nil }) {
        self.title = title; self.note = note; _selection = selection; self.options = options; self.optionNote = optionNote
    }

    private var current: String { options.first { $0.0 == selection }?.1 ?? "" }

    var body: some View {
        #if os(tvOS)
        Button { choosing = true } label: { TVRowLabel(title: title, note: note, trailing: .value(current)) }
            .buttonStyle(TVRowStyle())
            .fullScreenCover(isPresented: $choosing) {
                TVPanel(title) {
                    TVOptionList(selection: $selection, options: options, optionNote: optionNote) { choosing = false }
                }
            }
        #else
        // A longer list, or choices that need a line of their own, get a page; a few short ones a menu.
        if options.count > 12 || options.contains(where: { optionNote($0.0) != nil }) {
            NavigationLink {
                SettingsPage(title: title) {
                    SettingsBlock {
                        SettingsOptionRows(selection: $selection, options: options, optionNote: optionNote)
                    }
                }
                .navigationBarTitleDisplayMode(.inline)
                .modifier(MiniPlayerClearance())
            } label: { SettingsRowText(title: title, value: current, note: note) }
        } else {
            Menu {
                Picker(title, selection: $selection) {
                    ForEach(options.indices, id: \.self) { index in Text(options[index].1).tag(options[index].0) }
                }
                .pickerStyle(.inline)
            } label: {
                SettingsRowText(title: title, value: current, note: note, opensMenu: true).contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(title).accessibilityValue(current).accessibilityHint(note ?? "")
            .accessibilityAddTraits(.isButton)
        }
        #endif
    }
}

#if os(iOS)
/// A row's words: name at the start, value at the end, help under the name. Large type puts the value under the name.
struct SettingsRowText: View {
    @Environment(\.dynamicTypeSize) private var textSize
    let title: String
    var value: String?
    var note: String?
    var opensMenu = false

    var body: some View {
        let words = VStack(alignment: .leading, spacing: 3) {
            Text(title)
            if textSize.isAccessibilitySize, let value { Text(value).foregroundStyle(Theme.muted) }
            if let note {
                Text(note).look(.note).foregroundStyle(Theme.muted).fixedSize(horizontal: false, vertical: true)
            }
        }
        if let value, !textSize.isAccessibilitySize {
            HStack(spacing: 12) {
                words
                Spacer(minLength: 0)
                HStack(spacing: 5) {
                    Text(value).multilineTextAlignment(.trailing)
                    if opensMenu { Image(systemName: "chevron.up.chevron.down").look(.small, .semibold).accessibilityHidden(true) }
                }
                .foregroundStyle(Theme.muted)
            }
        } else { words }
    }
}

struct SettingsOptionRows<Value: Hashable>: View {
    @Environment(\.dismiss) private var dismiss
    @Binding var selection: Value
    let options: [(Value, String)]
    var optionNote: (Value) -> String? = { _ in nil }
    /// A choice on a page of its own goes back to the row it came from; one of several lists on a page stays.
    var closes = true

    var body: some View {
        ForEach(options.indices, id: \.self) { index in
            let option = options[index]
            Button {
                selection = option.0
                if closes { dismiss() }
            } label: {
                HStack(spacing: 12) {
                    SettingsRowText(title: option.1, note: optionNote(option.0))
                    Spacer(minLength: 0)
                    if option.0 == selection {
                        Image(systemName: "checkmark").fontWeight(.semibold).foregroundStyle(Theme.amber).accessibilityHidden(true)
                    }
                }
                .contentShape(Rectangle())
            }
            .foregroundStyle(.primary)
            .accessibilityAddTraits(option.0 == selection ? .isSelected : [])
        }
    }
}
#endif

#if os(tvOS)
/// What is chosen while the remote is elsewhere has an amber picture.
struct ChosenLabel: LabelStyle {
    let chosen: Bool
    var ink: Color = Theme.text
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 14) { configuration.icon.foregroundStyle(chosen ? Theme.amber : ink); configuration.title }
    }
}

/// The one row shape on Apple TV's own pages and panels: settings, what to play, a title's More, filters.
enum TVRow {
    /// A long text under the remote is ringed, not filled.
    static let ring = DesignTokens.ringWidth
    static let inset: CGFloat = 28
    static let corner = Theme.panelCorner
}

struct TVRowStyle: ButtonStyle {
    var selected = false
    /// False for a row that only rests, such as Settings' groups while a page has the focus.
    var dims = true
    func makeBody(configuration: Configuration) -> some View { TVRowBody(configuration: configuration, selected: selected, dims: dims) }
}

private struct TVRowBody: View {
    let configuration: ButtonStyleConfiguration
    let selected: Bool
    let dims: Bool
    @Environment(\.isFocused) private var focused
    @Environment(\.isEnabled) private var enabled

    var body: some View {
        configuration.label
            .labelStyle(ChosenLabel(chosen: selected && !focused, ink: focused ? Theme.onFocused : Theme.text))
            .padding(.horizontal, TVRow.inset).padding(.vertical, 14)
            .frame(maxWidth: .infinity, minHeight: DesignTokens.settingsRow, alignment: .leading)
            .foregroundStyle(focused ? Theme.onFocused : Theme.text)
            .background(RoundedRectangle(cornerRadius: TVRow.corner, style: .continuous).fill(focused ? Theme.focused : .clear))
            .opacity(enabled || !dims ? (configuration.isPressed ? 0.85 : 1) : 0.45)
            .animation(Theme.focusMotion(focused), value: focused)
    }
}

/// Text the remote can rest on, with a quiet outline rather than a button's white.
struct TVReadable: ViewModifier {
    var on = true
    @FocusState private var focused: Bool
    @ViewBuilder func body(content: Content) -> some View {
        if on {
            content
                .background(RoundedRectangle(cornerRadius: TVRow.corner, style: .continuous).fill(Color.white.opacity(focused ? 0.10 : 0)))
                .focusable().focused($focused)
        } else { content }
    }
}

struct TVRowLabel: View {
    enum Trailing {
        case none, plain(String), value(String), toggle(Bool), radio(Bool)
    }
    let title: String
    var note: String?
    var trailing: Trailing = .none
    var destructive = false
    @Environment(\.isFocused) private var focused

    private var quiet: Color { focused ? Theme.onFocused.opacity(0.75) : Theme.muted }

    var body: some View {
        HStack(spacing: 24) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).look(.body)
                    .foregroundStyle(destructive ? DestructiveLabel.color(focused: focused) : focused ? Theme.onFocused : Theme.text)
                if let note { Text(note).look(.small).foregroundStyle(quiet).fixedSize(horizontal: false, vertical: true) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .multilineTextAlignment(.leading)
            switch trailing {
            case .none: EmptyView()
            case .plain(let text): Text(text).look(.small).foregroundStyle(quiet).lineLimit(1)
            case .value(let text):
                HStack(spacing: 14) {
                    if !text.isEmpty { Text(text).look(.small).foregroundStyle(quiet).lineLimit(1) }
                    Image(systemName: "chevron.forward").look(.small, .semibold).foregroundStyle(quiet).accessibilityHidden(true)
                }
                .frame(maxWidth: 420, alignment: .trailing)
                .fixedSize(horizontal: true, vertical: false)
            case .toggle(let on): TVSwitch(on: on, focused: focused)
            case .radio(let on):
                Image(systemName: on ? "largecircle.fill.circle" : "circle").look(.body).foregroundStyle(focused ? Theme.onFocused : (on ? Theme.amber : Theme.muted))
                    .accessibilityHidden(true)
            }
        }
    }
}

private struct TVSwitch: View {
    let on: Bool
    let focused: Bool
    var body: some View {
        Capsule()
            .fill(on ? (focused ? Theme.onFocused : Theme.amber) : (focused ? Theme.onFocused.opacity(0.25) : Theme.track))
            .frame(width: DesignTokens.switchWidth, height: DesignTokens.switchHeight)
            .overlay(alignment: on ? .trailing : .leading) {
                Circle().fill(on ? (focused ? Theme.amber : Theme.onAmber) : (focused ? Theme.focused : DesignTokens.switchOffKnob))
                    .frame(width: DesignTokens.switchKnob, height: DesignTokens.switchKnob)
                    .padding((DesignTokens.switchHeight - DesignTokens.switchKnob) / 2)
            }
            .animation(LookSettings.motion(.easeOut(duration: 0.15)), value: on)
            .accessibilityHidden(true)
    }
}

/// A panel on the trailing side over the dimmed page. Back closes it and focus returns to the row that opened it.
struct TVPanel<Content: View>: View {
    let title: String
    var width: CGFloat
    @ViewBuilder var content: () -> Content
    @State private var shown = false
    @Environment(\.accessibilityReduceMotion) private var still

    init(_ title: String, width: CGFloat = 760, @ViewBuilder content: @escaping () -> Content) {
        self.title = title; self.width = width; self.content = content
    }

    var body: some View {
        ZStack(alignment: .trailing) {
            Color.black.opacity(shown ? 0.55 : 0).ignoresSafeArea()
            if shown {
                VStack(alignment: .leading, spacing: 20) {
                    Text(title).look(.rowHeading).lineLimit(2).padding(.horizontal, TVRow.inset)
                        .accessibilityAddTraits(.isHeader)
                    ScrollView {
                        VStack(alignment: .leading, spacing: 4) { content() }.padding(.bottom, 60)
                    }
                }
                .padding(.top, 64).padding(.horizontal, 32)
                .frame(width: width, alignment: .leading)
                .frame(maxHeight: .infinity, alignment: .top)
                .background(TVPanelColor.fill)
                .clipShape(UnevenRoundedRectangle(topLeadingRadius: 28, bottomLeadingRadius: 28, style: .continuous))
                .transition(still ? .opacity : .move(edge: .trailing).combined(with: .opacity))
            }
        }
        .ignoresSafeArea()
        .presentationBackground(.clear)
        .onAppear { withAnimation(LookSettings.motion(.easeOut(duration: 0.22))) { shown = true } }
    }
}

enum TVPanelColor { static let fill = Color(red: 0.102, green: 0.122, blue: 0.176) }

/// The options of one choice, opened with the current one focused.
struct TVOptionList<Value: Hashable>: View {
    @Binding var selection: Value
    let options: [(Value, String)]
    var optionNote: (Value) -> String? = { _ in nil }
    /// False where another list on the same panel takes the focus first.
    var opens = true
    let done: () -> Void
    @FocusState private var focus: Int?

    var body: some View {
        ScrollViewReader { proxy in
            VStack(alignment: .leading, spacing: 4) {
                ForEach(options.indices, id: \.self) { index in
                    let option = options[index]
                    Button {
                        selection = option.0
                        done()
                    } label: {
                        TVRowLabel(title: option.1, note: optionNote(option.0), trailing: .radio(option.0 == selection))
                    }
                    .buttonStyle(TVRowStyle())
                    .focused($focus, equals: index)
                    .id(index)
                    .accessibilityAddTraits(option.0 == selection ? .isSelected : [])
                }
            }
            .onAppear {
                guard opens, let index = options.firstIndex(where: { $0.0 == selection }) else { return }
                proxy.scrollTo(index, anchor: .center)
                focus = index
            }
            .defaultFocus($focus, options.firstIndex { $0.0 == selection } ?? 0)
        }
    }
}
#endif

#if os(tvOS)
/// A small choice in a row over a page: a library's sort, filter and view, and its tabs (not outlined). A tab's filled
/// shape only ever says where the remote is; the open one has a bar under its word, so the two can't be mixed up.
struct TVChipStyle: ButtonStyle {
    var selected = false
    var outlined = true
    func makeBody(configuration: Configuration) -> some View { TVChipBody(configuration: configuration, selected: selected, outlined: outlined) }
}

private struct TVChipBody: View {
    let configuration: ButtonStyleConfiguration
    let selected: Bool
    let outlined: Bool
    @Environment(\.isFocused) private var focused
    @Environment(\.isEnabled) private var enabled

    var body: some View {
        configuration.label
            .labelStyle(ChosenLabel(chosen: selected && !focused, ink: focused ? Theme.onFocused : Theme.text))
            .look(.cardTitle).lineLimit(1).fixedSize()
            .padding(.horizontal, 24).frame(minWidth: DesignTokens.pillHeight, minHeight: DesignTokens.pillHeight)
            .foregroundStyle(focused ? Theme.onFocused : (selected || outlined ? Theme.text : Theme.muted))
            .background(Capsule().fill(focused ? Theme.focused : (outlined ? Theme.quietButton : .clear)))
            .overlay(alignment: .bottom) { if selected, !outlined, !focused { Theme.amber.frame(height: DesignTokens.chosenBar).padding(.horizontal, 24) } }
            .opacity(enabled ? (configuration.isPressed ? 0.85 : 1) : 0.45)
            .animation(Theme.focusMotion(focused), value: focused)
    }
}

/// A page's tabs. A filled pill is where the remote is; the open tab has a bar under its word.
struct TVTabs<Value: Hashable>: View {
    let tabs: [(Value, String)]
    let open: Value
    /// The page these tabs head, when it has another row of buttons it could open on instead.
    var page: Namespace.ID?
    /// What a long press on a tab offers.
    var menu: ((Value) -> AnyView)?
    /// Resting on a tab opens it. Not where each one is a read from the server: there OK does.
    var follows = true
    let choose: (Value) -> Void
    @FocusState private var focused: Value?
    @Namespace private var alone

    var body: some View {
        HStack(spacing: 10) {
            ForEach(tabs.indices, id: \.self) { index in
                let (value, name) = tabs[index]
                Button(name) { choose(value) }
                    .buttonStyle(TVChipStyle(selected: value == open, outlined: false))
                    .focused($focused, equals: value)
                    .prefersDefaultFocus(value == open, in: page ?? alone)
                    .accessibilityAddTraits(value == open ? .isSelected : [])
                    .modifier(TabMenu(content: menu?(value)))
            }
        }
        .focusSection()
        .defaultFocus($focused, open, priority: .userInitiated)
        // Up from the page lands on the nearest tab; the one that is open is where the viewer was.
        .onChange(of: focused) { before, now in if before == nil, let now, now != open { focused = open } }
        // Going past a tab doesn't open it.
        .task(id: focused) {
            guard follows, let focused, focused != open else { return }
            try? await Task.sleep(for: .milliseconds(250))
            if !Task.isCancelled { choose(focused) }
        }
    }
}

private struct TabMenu: ViewModifier {
    let content: AnyView?
    func body(content tab: Content) -> some View {
        if let content { tab.contextMenu { content } } else { tab }
    }
}

/// Words that only look like a button while the remote is on them.
struct TVQuietStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { TVQuietBody(configuration: configuration) }
}

private struct TVQuietBody: View {
    let configuration: ButtonStyleConfiguration
    @Environment(\.isFocused) private var focused
    var body: some View {
        configuration.label
            .look(.body).lineLimit(1)
            .foregroundStyle(focused ? Theme.onFocused : Theme.muted)
            .padding(.horizontal, 22).frame(minHeight: 58)
            .background(RoundedRectangle(cornerRadius: TVRow.corner, style: .continuous).fill(focused ? Theme.focused : .clear))
            .padding(.leading, -22)
            .animation(Theme.focusMotion(focused), value: focused)
    }
}

/// A small round button beside a row: quiet until the remote is on it.
struct TVBesideRowStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { TVBesideRowBody(configuration: configuration) }
}

private struct TVBesideRowBody: View {
    let configuration: ButtonStyleConfiguration
    @Environment(\.isFocused) private var focused
    var body: some View {
        configuration.label.labelStyle(.iconOnly).font(.system(size: 26, weight: .semibold)).frame(width: 60, height: 60)
            .foregroundStyle(focused ? Theme.onFocused : Theme.muted)
            .background(Circle().fill(focused ? Theme.focused : .clear))
            .scaleEffect(configuration.isPressed ? DesignTokens.pressScale : 1)
            .animation(Theme.focusMotion(focused), value: focused)
    }
}

struct TVLetterStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { TVLetterBody(configuration: configuration) }
}

private struct TVLetterBody: View {
    let configuration: ButtonStyleConfiguration
    @Environment(\.isFocused) private var focused
    var body: some View {
        configuration.label
            .font(.system(size: 20, weight: .semibold))
            .foregroundStyle(focused ? Theme.onFocused : Theme.muted)
            .frame(width: 40, height: 33)
            .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(focused ? Theme.focused : .clear).padding(.horizontal, -4))
            .scaleEffect(focused ? 1.25 : 1)
    }
}
#endif

#if os(iOS)
/// A page's tabs on touch: the open one has the amber bar.
struct LookTabStyle: ButtonStyle {
    let open: Bool
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .look(.cardTitle).lineLimit(1)
            .foregroundStyle(open ? Theme.text : Theme.muted)
            .frame(minHeight: DesignTokens.tabHeight)
            .overlay(alignment: .bottom) { if open { Theme.amber.frame(height: DesignTokens.chosenBar) } }
            .opacity(configuration.isPressed ? 0.7 : 1)
            .contentShape(Rectangle())
    }
}
#endif
