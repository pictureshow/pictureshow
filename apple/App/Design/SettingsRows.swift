// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI

// The rows Settings is made of. Every row says what it is, its value, and under it, when the name isn't enough, one short
// line of help. iPhone and iPad draw them as a system form; Apple TV has its own rows, because the system's dim the help
// line on the focused row and open choices on pages that lose the place.

/// One page of settings: a system form on touch, a scrolling column on Apple TV.
struct SettingsPage<Content: View>: View {
    var title: String?
    #if os(iOS)
    @Environment(\.settingsPane) private var pane
    #endif
    @ViewBuilder var content: () -> Content

    var body: some View {
        #if os(tvOS)
        ScrollView {
            VStack(alignment: .leading, spacing: 4) {
                if let title {
                    Text(title).font(.title3.weight(.semibold)).padding(.horizontal, TVRow.inset).padding(.bottom, 16)
                        .accessibilityAddTraits(.isHeader)
                }
                content()
            }
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        #else
        VStack(alignment: .leading, spacing: 0) {
            if pane, let title {
                Text(title).font(.largeTitle.weight(.bold)).padding(.leading, 40).padding(.top, 20)
                    .accessibilityAddTraits(.isHeader)
            }
            Form { Group { content() }.listRowBackground(Theme.surface) }
                .scrollContentBackground(.hidden)
                .contentMargins(.top, pane ? 12 : nil, for: .scrollContent)
        }
        .pageBackground()
        .navigationTitle(title ?? "")
        .toolbar(pane ? .hidden : .automatic, for: .navigationBar)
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
                Text(title).font(.caption.weight(.semibold)).foregroundStyle(Theme.accent)
                    .padding(.horizontal, TVRow.inset).padding(.top, 22).padding(.bottom, 4)
                    .accessibilityAddTraits(.isHeader)
            }
            content()
        }
        #else
        if let title {
            Section { content() } header: { Text(title).foregroundStyle(Theme.accent).textCase(nil) }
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
            .font(.caption)
            .padding(.horizontal, TVRow.inset).padding(.vertical, 8)
            #else
            .font(.footnote)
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
                .font(.callout.weight(.medium))
                #endif
            Text(value).font(platformValue(tv: .caption, touch: .footnote)).foregroundStyle(Theme.muted)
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
        NavigationLink { destination() } label: {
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
            if textSize.isAccessibilitySize, let value { Text(value).foregroundStyle(Theme.accent) }
            if let note {
                Text(note).font(.footnote).foregroundStyle(Theme.muted).fixedSize(horizontal: false, vertical: true)
            }
        }
        if let value, !textSize.isAccessibilitySize {
            HStack(spacing: 12) {
                words
                Spacer(minLength: 0)
                HStack(spacing: 5) {
                    Text(value).multilineTextAlignment(.trailing)
                    if opensMenu { Image(systemName: "chevron.up.chevron.down").font(.caption.weight(.semibold)).accessibilityHidden(true) }
                }
                .foregroundStyle(opensMenu ? Theme.accent : Theme.muted)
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
                        Image(systemName: "checkmark").fontWeight(.semibold).foregroundStyle(Theme.accent).accessibilityHidden(true)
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
/// The one row shape on Apple TV's own pages and panels: settings, what to play, a title's More, filters.
enum TVRow {
    static let inset: CGFloat = 28
    static let corner: CGFloat = 16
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
            .padding(.horizontal, TVRow.inset).padding(.vertical, 14)
            .frame(maxWidth: .infinity, minHeight: 72, alignment: .leading)
            .foregroundStyle(focused ? Theme.onFocused : (selected ? Theme.onSelected : Color.white))
            .background(RoundedRectangle(cornerRadius: TVRow.corner, style: .continuous)
                .fill(focused ? Theme.focused : (selected ? Theme.selected.opacity(0.55) : .clear)))
            .opacity(enabled || !dims ? (configuration.isPressed ? 0.85 : 1) : 0.45)
            .animation(LookSettings.motion(.easeOut(duration: 0.12)), value: focused)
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
                Text(title).font(.callout.weight(.medium))
                    .foregroundStyle(destructive ? AnyShapeStyle(DestructiveLabel.color(focused: focused)) : AnyShapeStyle(.foreground))
                if let note { Text(note).font(.caption2).foregroundStyle(quiet).fixedSize(horizontal: false, vertical: true) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .multilineTextAlignment(.leading)
            switch trailing {
            case .none: EmptyView()
            case .plain(let text): Text(text).font(.caption).foregroundStyle(quiet).lineLimit(1)
            case .value(let text):
                HStack(spacing: 14) {
                    if !text.isEmpty { Text(text).font(.caption).foregroundStyle(quiet).lineLimit(1) }
                    Image(systemName: "chevron.forward").font(.caption.weight(.semibold)).foregroundStyle(quiet).accessibilityHidden(true)
                }
                .frame(maxWidth: 420, alignment: .trailing)
                .fixedSize(horizontal: true, vertical: false)
            case .toggle(let on): TVSwitch(on: on, focused: focused)
            case .radio(let on):
                Image(systemName: on ? "largecircle.fill.circle" : "circle").font(.body).foregroundStyle(focused ? Theme.onFocused : (on ? Theme.accent : Theme.muted))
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
            .fill(on ? DesignTokens.switchOn : (focused ? Theme.onFocused.opacity(0.25) : Color.white.opacity(0.16)))
            .overlay { if !on { Capsule().strokeBorder(focused ? Theme.onFocused.opacity(0.6) : Theme.outline, lineWidth: 2) } }
            .frame(width: 72, height: 42)
            .overlay(alignment: on ? .trailing : .leading) {
                Circle().fill(on ? DesignTokens.switchKnob : (focused ? Theme.onFocused : Theme.muted))
                    .frame(width: on ? 30 : 22, height: on ? 30 : 22).padding(on ? 6 : 10)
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
                    Text(title).font(.title3.weight(.semibold)).lineLimit(2).padding(.horizontal, TVRow.inset)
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
            .font(.caption.weight(.semibold)).lineLimit(1).fixedSize()
            .padding(.horizontal, 24).frame(minWidth: 66, minHeight: 58)
            .foregroundStyle(focused ? Theme.onFocused : (selected && outlined ? Theme.onSelected : (selected || outlined ? Color.white : Theme.muted)))
            .background(Capsule().fill(focused ? Theme.focused : (selected && outlined ? Theme.selected : .clear)))
            .overlay(alignment: .bottom) { if selected, !outlined { Capsule().fill(focused ? Theme.onFocused : Theme.accent).frame(width: 34, height: 5).padding(.bottom, 6) } }
            .overlay { if outlined, !focused, !selected { Capsule().strokeBorder(Theme.outline.opacity(0.7), lineWidth: 2) } }
            .opacity(enabled ? (configuration.isPressed ? 0.85 : 1) : 0.45)
            .animation(LookSettings.motion(.easeOut(duration: 0.12)), value: focused)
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
            .font(.callout).lineLimit(1)
            .foregroundStyle(focused ? Theme.onFocused : Color.white.opacity(0.8))
            .padding(.horizontal, 22).frame(minHeight: 58)
            .background(RoundedRectangle(cornerRadius: TVRow.corner, style: .continuous).fill(focused ? Theme.focused : .clear))
            .padding(.leading, -22)
            .animation(LookSettings.motion(.easeOut(duration: 0.12)), value: focused)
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
