// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore
#if os(tvOS)
import CoreImage
import CoreImage.CIFilterBuiltins
#endif

/// The page every step of signing in stands on: the name at the top, then what to do.
struct SignInPage<Content: View>: View {
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var width
    @Environment(\.verticalSizeClass) private var height
    /// On an iPad it stands nearer the middle, still above the keyboard.
    private var tall: Bool { width == .regular && height == .regular }
    #endif
    /// Something is typed here: the page moves up, so the keyboard covers none of it.
    var typing = false
    @ViewBuilder let content: Content
    var body: some View {
        ScrollView {
            #if os(tvOS)
            VStack(alignment: .leading, spacing: 150) {
                Wordmark()
                content
            }
            .padding(.horizontal, 192).padding(.top, 54).padding(.bottom, 80)
            .frame(maxWidth: .infinity, alignment: .leading)
            #else
            VStack(spacing: typing ? 36 : tall ? 88 : 128) {
                Wordmark(role: TypeRole(size: 48, line: 56, weight: 700, display: true)).padding(.top, typing ? (tall ? 90 : 8) : tall ? 190 : 56)
                content
            }
            .frame(maxWidth: 480)
            .padding(.horizontal, Theme.gutter).padding(.bottom, 32)
            .frame(maxWidth: .infinity)
            #endif
        }
        #if os(tvOS)
        .ignoresSafeArea()
        #else
        .scrollDismissesKeyboard(.interactively)
        #endif
        .background { PosterWall() }
    }
}

/// Behind signing in: rows of posters, dimmed, drifting slowly aside; still with Reduce Motion on.
struct PosterWall: View {
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var across
    @Environment(\.verticalSizeClass) private var down
    private var tall: Bool { across == .regular && down == .regular }
    private var width: CGFloat { tall ? 150 : 104 }
    #else
    private let width: CGFloat = 220
    #endif
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var away = false
    @State private var posters: [UIImage] = []
    private let gap: CGFloat = platformValue(tv: 24, touch: 12)

    var body: some View {
        GeometryReader { geo in
            let turn = (width + gap) * CGFloat(max(1, posters.count))
            VStack(alignment: .leading, spacing: gap) {
                ForEach(0..<Int(geo.size.height / (width * 1.5 + gap)) + 2, id: \.self) { row in
                    HStack(spacing: gap) {
                        // Each row starts elsewhere in the set, so no poster stands under itself.
                        ForEach(0..<posters.count * 2 + (posters.isEmpty ? 0 : Int(geo.size.width / (width + gap))), id: \.self) { place in
                            Image(uiImage: posters[(place + row * 5) % posters.count]).resizable().frame(width: width, height: width * 1.5)
                                .clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
                        }
                    }
                }
            }
            .offset(x: -gap * 3 - (away ? turn : 0), y: -width * 0.4)
            .opacity(posters.isEmpty ? 0 : 0.35)
            .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading).clipped()
        }
        .overlay {
            // The words stand on the left of a television and in the lower half of a phone.
            #if os(tvOS)
            LinearGradient(stops: [.init(color: Theme.background.opacity(0.85), location: 0.45), .init(color: Theme.background.opacity(0.2), location: 1)], startPoint: .leading, endPoint: .trailing)
            #else
            LinearGradient(stops: [.init(color: Theme.background.opacity(0), location: 0), .init(color: Theme.background.opacity(0.55), location: 0.3), .init(color: Theme.background, location: tall ? 0.9 : 0.62)], startPoint: .top, endPoint: .bottom)
            // On an iPad they stand in the middle, with covers all around.
            if tall { RadialGradient(stops: [.init(color: Theme.background.opacity(0.92), location: 0.5), .init(color: Theme.background.opacity(0), location: 1)], center: UnitPoint(x: 0.5, y: 0.38), startRadius: 0, endRadius: 560) }
            #endif
        }
        .background(Theme.background)
        .ignoresSafeArea()
        .accessibilityHidden(true)
        .task {
            let found = (1...12).compactMap { Bundle.main.url(forResource: String(format: "%02d", $0), withExtension: "webp", subdirectory: "signin-wall").flatMap { UIImage(contentsOfFile: $0.path) } }
            var ready: [UIImage] = []
            for image in found { ready.append(await image.byPreparingForDisplay() ?? image) }
            withAnimation(.easeOut(duration: DesignTokens.loadingFade)) { posters = ready }
            guard !reduceMotion, !ready.isEmpty else { return }
            withAnimation(.linear(duration: Double(ready.count) * 40).repeatForever(autoreverses: false)) { away = true }
        }
    }
}

/// A viewer or a server to go on with.
struct SignInCard: View {
    let symbol, name, line: String
    var busy = false
    /// The largest text needs more lines: which device it is and what to do are what this page is about.
    @Environment(\.dynamicTypeSize) private var textSize
    var body: some View {
        HStack(spacing: platformValue(tv: 24, touch: 16)) {
            if !textSize.isAccessibilitySize {
                Image(systemName: symbol).font(.system(size: platformValue(tv: 36, touch: 22))).foregroundStyle(Theme.muted).frame(width: platformValue(tv: 48, touch: 28))
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(name).look(.button).lineLimit(textSize.isAccessibilitySize ? 3 : 1)
                if !line.isEmpty { Text(line).look(.small).foregroundStyle(Theme.muted).lineLimit(textSize.isAccessibilitySize ? 6 : 2) }
            }
            Spacer(minLength: 0)
            if busy { ProgressView() } else { Image(systemName: "chevron.right").foregroundStyle(Theme.muted) }
        }
        .multilineTextAlignment(.leading)
        .padding(.horizontal, platformValue(tv: 28, touch: 16)).padding(.vertical, 12)
        .frame(maxWidth: .infinity, minHeight: platformValue(tv: 120, touch: 78), alignment: .leading)
        .background(RoundedRectangle(cornerRadius: Theme.panelCorner, style: .continuous).fill(Theme.surface))
        #if os(iOS)
        .overlay(RoundedRectangle(cornerRadius: Theme.panelCorner, style: .continuous).strokeBorder(DesignTokens.fieldEdge.opacity(0.6)))
        #endif
        .contentShape(Rectangle())
    }
}

extension View {
    #if os(iOS)
    /// A choice in words alone, as easy to hit as a button.
    fileprivate func quietLine() -> some View { buttonStyle(.plain).look(.button).foregroundStyle(Theme.muted).frame(maxWidth: .infinity, minHeight: 44) }
    #endif
    @ViewBuilder fileprivate func signInCard() -> some View {
        #if os(tvOS)
        buttonStyle(TVCardStyle(shape: RoundedRectangle(cornerRadius: Theme.panelCorner, style: .continuous)))
        #else
        buttonStyle(.plain)
        #endif
    }

    #if os(iOS)
    /// A filled field with an edge, which turns to the text's colour while it is typed in.
    func lookField(focused: Bool = false) -> some View {
        textFieldStyle(.plain).look(.body)
            .padding(.horizontal, 16).frame(minHeight: DesignTokens.fieldHeight)
            .background(RoundedRectangle(cornerRadius: Theme.panelCorner, style: .continuous).fill(Theme.surface))
            .overlay(RoundedRectangle(cornerRadius: Theme.panelCorner, style: .continuous).strokeBorder(focused ? Theme.text : DesignTokens.fieldEdge, lineWidth: focused ? 2 : 1))
    }
    #endif
}

/// Leaves the sheet it stands in. A page that opens others mustn't hold `dismiss` itself: SwiftUI then lays it out again and again
/// once something is asked over one of them.
struct LeaveButton: View {
    let title: String
    @Environment(\.dismiss) private var dismiss
    init(_ title: String) { self.title = title }
    var body: some View { Button(title) { dismiss() } }
}

/// Step 1: choose or type a server.
struct SignInFlowView: View {
    @EnvironmentObject private var app: AppModel
    var isAddingAccount = false
    @State private var address = ""
    @State private var pending: SignInHeaders?
    @State private var editingHeaders = false
    @State private var headers: [CustomHeader] = []
    @State private var field = ""
    @State private var value = ""
    @State private var connecting = false
    @State private var error: String?
    @State private var server: Server?
    @StateObject private var search = ServerSearch()
    #if os(iOS)
    /// JOIN-02: signed-in Pictureshows at home that can let this device in.
    @StateObject private var joining = Joining()
    @State private var helper: Joining.Helper?
    /// JOIN-07: this viewer's own sign-ins in their iCloud Keychain.
    @ObservedObject private var kept = KeptSignIns.shared
    @State private var goingOn: String?
    #else
    /// JOIN-02: this Apple TV wants in; a phone lets it.
    @StateObject private var newDevice = NewDevice()
    /// Address and name came from the phone, the password is asked for here.
    @State private var handedOver: HandedOver?
    private struct HandedOver: Hashable {
        let server: Server, user: String
        static func == (a: Self, b: Self) -> Bool { a.server == b.server && a.user == b.user }
        func hash(into hasher: inout Hasher) { hasher.combine(server.url); hasher.combine(user) }
    }
    #endif
    /// The found server being opened.
    @State private var opening: String?
    /// The address field comes only once it is asked for.
    @State private var typing = false
    @FocusState private var addressFocused: Bool
    @FocusState private var foundFocused: String?
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        SignInPage(typing: typing) { columns }
        #if os(tvOS)
        .onExitCommand(perform: typing ? { typing = false; error = nil; focusSoon(Self.typeRow) } : nil)
        .navigationDestination(item: $handedOver) { PasswordView(server: $0.server, username: $0.user, deviceID: DeviceIdentity.make(), pending: pending) }
        .onAppear {
            newDevice.arrived = { arrived($0) }
            newDevice.start()
            if !knowsSomething, foundFocused == nil { focusSoon(newlyFound.first?.id ?? Self.typeRow) }
        }
        .onDisappear { newDevice.stop() }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background { newDevice.stop() } else if phase == .active, server == nil, handedOver == nil { newDevice.start() }
        }
        #endif
        .navigationDestination(item: $server) { server in UserPickerView(server: server, pending: pending) }
        #if os(iOS)
        // On a TV the remote's Back closes it, and a button would cover the name.
        .toolbar {
            if isAddingAccount {
                ToolbarItem(placement: .cancellationAction) { LeaveButton(tr("Cancel")) }
            }
        }
        .navigationBarTitleDisplayMode(.inline)
        .navigationDestination(item: $helper) { JoinCodePage(helper: $0, joining: joining) }
        .onAppear { kept.refresh(); if search.state != .unasked { joining.start() } }
        .onDisappear { if helper == nil { joining.stop() } }
        .onChange(of: search.state) { before, _ in if before == .unasked { joining.start() } }
        #endif
        .onAppear {
            search.appeared()
            if let known = app.addressToAdd { app.addressToAdd = nil; address = known; typing = true; Task { await connect() } }
        }
        .onDisappear { search.stop() }
        // A viewer signing in again covers this page with a sheet, which isn't leaving it: nobody is to be found or asked meanwhile.
        .onChange(of: app.signingInAgain == nil) { _, back in
            #if os(tvOS)
            if back, server == nil, handedOver == nil { newDevice.start(); search.appeared() } else { newDevice.stop(); search.stop() }
            #else
            if back, server == nil, helper == nil { if search.state != .unasked { joining.start() }; search.appeared() } else { joining.stop(); search.stop() }
            #endif
        }
        .alert(tr("Is this yours?"), isPresented: Binding(get: { asked != nil }, set: { if !$0 { asked = nil } }), presenting: asked) { found in
            Button(tr("Yes, sign in")) { server = found }
            Button(tr("No"), role: .cancel) {}
        } message: { found in
            Text(tr("{address} answered on this network. Go on only if you know this address.", ["address": found.url.absoluteString]))
        }
        .alert(tr("Connect without encryption?"), isPresented: Binding(get: { insecure != nil }, set: { if !$0 { insecure = nil } }), presenting: insecure) { url in
            Button(tr("Connect")) { Task { await connect(agreed: url) } }
            Button(tr("Cancel"), role: .cancel) {}
        } message: { url in
            Text(ClientError.unencrypted(url).localizedDescription)
        }
        // On Wi-Fi again.
        .onChange(of: scenePhase) { _, phase in
            if phase == .active, search.state == .offNetwork || search.state == .refused { search.look() }
            #if os(iOS)
            // The system closes every door of an app that isn't on screen.
            if phase == .active { kept.refresh() }
            if phase == .background { joining.stop() } else if phase == .active, search.state != .unasked, server == nil { joining.start() }
            #endif
        }
        .onChange(of: search.found) { before, now in
            // AUTH-02: a server found while nothing was pressed or typed is where to go on.
            #if os(tvOS)
            guard before.isEmpty, !knowsSomething, !typing, foundFocused == nil || foundFocused == Self.typeRow, let first = now.first else { return }
            focusSoon(first.id)
            #endif
        }
    }

    #if os(tvOS)
    // Not shown: focus identifier.
    private static let typeRow = "type an address"
    /// Focus set before the row is on the page and the page has its first focus is lost.
    private func focusSoon(_ row: String) { Task { try? await Task.sleep(for: .milliseconds(700)); if !typing { foundFocused = row } } }
    private func arrived(_ arrival: NewDevice.Arrival) {
        switch arrival {
        case .signedIn(let account, let headers):
            do {
                try HeaderStore.save(headers, server: account.server)
                app.remember(account.server)
                app.signedIn(account)
            } catch { foundProblem = error.localizedDescription }
        case .password(let server, let user, let headers):
            pending = headers
            app.remember(server)
            handedOver = HandedOver(server: server, user: user)
        }
    }
    #endif

    /// On a TV what is known stands on the left, and on the right the code a phone lets it in with.
    @ViewBuilder private var columns: some View {
        #if os(tvOS)
        HStack(alignment: .top, spacing: 96) {
            VStack(alignment: .leading, spacing: 48) {
                if typing { addressForm } else {
                    known
                    Button { typing = true; error = nil; addressFocused = true } label: { SignInCard(symbol: "keyboard", name: tr("Type an address"), line: "") }
                        .signInCard().focused($foundFocused, equals: Self.typeRow)
                }
            }
            .frame(maxWidth: 720, alignment: .leading).focusSection()
            NewDeviceCode(device: newDevice).frame(maxWidth: 720, alignment: .leading)
        }
        #else
        VStack(alignment: .leading, spacing: 32) {
            if typing {
                addressForm
                Button(tr("Look for servers instead")) { typing = false; error = nil; search.appeared() }.quietLine()
            } else {
                known
                VStack(spacing: 4) {
                    if !nothingYet, search.state != .looking { Button(tr("Look for servers on this Wi-Fi")) { lookedFor = true; search.look() }.quietLine() }
                    Button(tr("Type an address")) { typing = true; error = nil; addressFocused = true }.quietLine()
                }
            }
        }
        #endif
    }

    private var knowsSomething: Bool { !app.servers.isEmpty || (!app.accounts.isEmpty && !isAddingAccount) }
    @ViewBuilder private var known: some View {
        if !app.accounts.isEmpty && !isAddingAccount { savedAccounts }
        #if os(iOS)
        if !ownSignIns.isEmpty { goOn }
        if !joining.cards.isEmpty { helpers }
        if !newlyFound.isEmpty { foundServers } else if lookedFor || !knowsSomething, joining.cards.isEmpty, ownSignIns.isEmpty { searching }
        #else
        if !newlyFound.isEmpty { foundServers } else { searching }
        #endif
        if !app.servers.isEmpty { rememberedServers }
        if !typing, opening == nil, !foundProblem.isEmpty { problem(foundProblem) }
    }
    /// Nothing to choose from; the page says how the search stands and what to do.
    private var nothingYet: Bool {
        #if os(iOS)
        !knowsSomething && newlyFound.isEmpty && joining.cards.isEmpty && ownSignIns.isEmpty
        #else
        !knowsSomething && newlyFound.isEmpty
        #endif
    }
    /// A server already used stands under "Choose your server" with the address that worked. Whoever looks for it because that
    /// address works no longer gets it with the one it has now.
    private var newlyFound: [FoundServer] { lookedFor ? search.found : search.found.filter { found in !app.servers.contains { $0.serverId == found.id } } }
    @State private var lookedFor = false
    @State private var foundProblem = ""
    /// The found server the viewer is asked about before a code or a password goes to it.
    @State private var asked: Server?
    /// AUTH-29: away from home, only this address answered, without encryption.
    @State private var insecure: URL?

    #if os(iOS)
    private var ownSignIns: [KeptSignIns.Kept] { kept.all.filter { one in !app.pins.hasPin(one.id) && !app.accounts.contains { $0.key == one.id && $0.isSignedIn } } }
    private var goOn: some View {
        VStack(alignment: .leading, spacing: 12) {
            ForEach(ownSignIns) { one in
                Button { Task { await goOn(as: one) } } label: {
                    HStack(spacing: 10) {
                        if goingOn == one.id { ProgressView().tint(Theme.onMain) }
                        Text(tr("Continue as {user}", ["user": one.account.username]))
                    }
                    .frame(maxWidth: .infinity)
                }
                .primaryAction().disabled(goingOn != nil)
            }
            Text(tr("From your iCloud Keychain.")).look(.small).foregroundStyle(Theme.muted).frame(maxWidth: .infinity)
        }
    }
    private func goOn(as one: KeptSignIns.Kept) async {
        goingOn = one.id; foundProblem = ""
        defer { goingOn = nil }
        do {
            guard let (account, headers) = try await kept.open(one) else { return }
            try HeaderStore.save(headers, server: account.server)
            app.remember(account.server)
            app.signedIn(account)
        } catch { foundProblem = error.localizedDescription }
    }
    private var helpers: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionHeader(title: tr("Found at home"))
            ForEach(joining.cards) { card in
                Button { helper = card.helper } label: { SignInCard(symbol: card.helper.device.symbol, name: card.helper.device.title, line: tr("Signed in. Type the code it shows.")) }.signInCard()
            }
        }
    }
    private var otherWays: Bool { !joining.cards.isEmpty || !ownSignIns.isEmpty }
    #else
    private let otherWays = false
    #endif

    private var foundServers: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionHeader(title: otherWays ? tr("Or sign in with a password") : tr("Found at home"))
            ForEach(newlyFound) { found in
                Button { Task { await open(found) } } label: {
                    SignInCard(symbol: "server.rack", name: found.title(among: search.found), line: found.address, busy: opening == found.id)
                }
                .signInCard()
                .focused($foundFocused, equals: found.id)
                .disabled(opening != nil)
            }
        }
    }

    /// How the search stands while there is no server to show.
    @ViewBuilder private var searching: some View {
        VStack(alignment: .leading, spacing: 14) {
            switch search.state {
            case .unasked:
                SectionHeader(title: tr("Find your server"))
                // For translators: {device} is a product name such as iPhone or iPad.
                Text(tr("Pictureshow looks for Jellyfin on this Wi-Fi. Your {device} will ask for permission first.", ["device": UIDevice.current.model])).look(.body).foregroundStyle(Theme.muted)
                Button { search.look() } label: { Text(tr("Find my server")).frame(maxWidth: .infinity) }.primaryAction()
            case .looking:
                HStack(spacing: 14) {
                    ProgressView()
                    Text(isTelevision ? tr("Looking for servers on this network…") : tr("Looking for servers on this Wi-Fi…")).look(.body)
                }
                .frame(minHeight: platformValue(tv: 58, touch: 44))
            case .done:
                SectionHeader(title: isTelevision ? tr("No server found on this network") : tr("No server found on this network"))
                if !isTelevision {
                    Text(tr("Already signed in on another phone or tablet? In Pictureshow there, open Settings → Account → Add a device. It then shows up here.")).look(.body).foregroundStyle(Theme.muted)
                    // For translators: {device} is a product name such as iPhone or iPad.
                    Text(tr("If not, check that the server is on, and on the same Wi-Fi as this {device}.", ["device": UIDevice.current.model])).look(.body).foregroundStyle(Theme.muted)
                }
                again
            case .refused:
                SectionHeader(title: tr("Pictureshow can't look around your network"))
                Text(tr("Turn on Local Network for it in Settings.")).look(.body).foregroundStyle(Theme.muted)
                #if os(iOS)
                Button { if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) } } label: { Text(tr("Open Settings")).frame(maxWidth: .infinity) }.primaryAction()
                #endif
                again
            case .offNetwork:
                if isTelevision {
                    SectionHeader(title: tr("Not connected to a network"))
                } else {
                    // For translators: {device} is a product name such as iPhone or iPad.
                    SectionHeader(title: tr("This {device} isn't on Wi-Fi", ["device": UIDevice.current.model]))
                }
                again
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .animation(.easeOut(duration: DesignTokens.loadingFade), value: search.state)
    }
    private var again: some View {
        Button { search.look() } label: { Text(tr("Search again")).frame(maxWidth: platformValue(tv: nil, touch: .infinity)) }.secondaryAction()
    }

    /// Nothing the viewer typed goes along: anything on this network can call itself a server (AUTH-21).
    private func open(_ found: FoundServer) async {
        guard opening == nil else { return }
        opening = found.id; foundProblem = ""; pending = nil
        defer { opening = nil }
        let client = AppModel.makeClient(deviceID: DeviceIdentity.make(), pending: nil)
        var last: Error = ClientError.network
        for address in found.addresses {
            do { asked = try await client.discover(address: ServerURLs.suggested(address), timeout: 5); return }
            catch ClientError.unencrypted(let url) { insecure = url; return }
            catch { last = error }
        }
        foundProblem = (last as? ClientError) == .network ? tr("This server was found but doesn't answer. Try again, or type its address.") : last.localizedDescription
    }

    /// Every saved viewer. A signed-in one opens straight away; a signed-out one keeps its card (AUTH-10)
    /// and asks only for the password.
    private var savedAccounts: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionHeader(title: tr("Who's watching?"))
            FacePicker(adds: false)
            NavigationLink(tr("Manage profiles")) { ManageProfilesPage().modifier(MiniPlayerClearance()) }.secondaryAction()
        }
    }

    private var rememberedServers: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionHeader(title: tr("Choose your server"))
            ForEach(app.servers, id: \.url) { server in
                Button { self.server = server } label: {
                    SignInCard(symbol: "server.rack", name: server.displayName(among: app.servers) ?? tr("Your server"), line: server.url.absoluteString)
                }
                .signInCard()
                .contextMenu {
                    Button(role: .destructive) { app.forget(server) } label: { Label(tr("Forget server"), systemImage: "trash") }
                }
            }
        }
    }

    @ViewBuilder private var problem: some View { if let error { problem(error) } }
    private func problem(_ words: String) -> some View {
        Label(words, systemImage: "exclamationmark.triangle.fill")
            .look(.body).foregroundStyle(Theme.warning)
            .accessibilityAddTraits(.isStaticText)
    }

    private var addressForm: some View {
        VStack(alignment: .leading, spacing: 14) {
            SectionHeader(title: tr("Type an address"))
            #if os(iOS)
            // Above the field: below it the keyboard covers the words.
            problem
            #endif
            TextField(tr("Server address"), text: $address)
                .textContentType(.URL)
                #if os(iOS)
                .keyboardType(.URL)
                .textInputAutocapitalization(.never)
                .lookField(focused: addressFocused)
                #endif
                .autocorrectionDisabled()
                .focused($addressFocused)
                .submitLabel(.go)
                .onSubmit { Task { await connect() } }
                .accessibilityLabel(tr("Server address"))
                .onChange(of: address) {
                    error = nil
                    pending = nil
                    headers = []
                    value = ""
                }
            #if os(tvOS)
            problem
            #endif
            Button { Task { await connect() } } label: {
                HStack(spacing: 10) {
                    if connecting { ProgressView().tint(Theme.onMain) }
                    Text(connecting ? tr("Connecting…") : tr("Connect"))
                }
                .frame(maxWidth: platformValue(tv: 420, touch: .infinity))
            }
            .primaryAction()
            .disabled(connecting)
            Button(editingHeaders ? tr("Fewer options") : headers.isEmpty ? tr("More options") : tr("Custom headers ({count})", ["count": counted(headers.count)])) {
                editingHeaders.toggle()
            }
            #if os(tvOS)
            .buttonStyle(TVQuietStyle())
            #else
            .quietLine()
            #endif
            if editingHeaders {
                SectionHeader(title: tr("Custom headers"))
                Text(tr("Sent only to this HTTPS server. Saved in Keychain when you sign in.")).look(.note)
                ForEach(headers, id: \.name) { header in
                    Button(tr("Remove {name}", ["name": header.name]), role: .destructive) { headers.removeAll { $0 == header } }
                }
                TextField(tr("Header name"), text: $field).autocorrectionDisabled()
                    #if os(iOS)
                    .textInputAutocapitalization(.never).lookField()
                    #endif
                SecureField(tr("Header value"), text: $value)
                    #if os(iOS)
                    .lookField()
                    #endif
                Button(tr("Add header")) {
                    do {
                        let replacing = headers.contains { $0.name.lowercased() == field.lowercased() }
                        let added = try CustomHeader.validate(name: field, value: value, existingCount: headers.count, replacingExisting: replacing).get()
                        headers = added.merged(into: headers)
                        field = ""; value = ""; self.error = nil
                    } catch { self.error = error.localizedDescription }
                }
            }
        }
    }

    /// `agreed` is the address the viewer has just said yes to, and no other.
    private func connect(agreed: URL? = nil) async {
        guard !connecting else { return }
        guard let text = agreed?.absoluteString ?? address.nilIfBlank else { error = Self.typeAnAddress; addressFocused = true; return }
        connecting = true; error = nil
        defer { connecting = false }
        do {
            let draft = ServerHeaders.pendingOrigins(text).first.flatMap { SignInHeaders(origin: $0, headers: headers) }
            guard headers.isEmpty || draft != nil else { self.error = tr("Use an HTTPS address for custom headers."); return }
            let addressToTry = draft != nil && !text.contains("://") ? "https://" + text : text
            let client = AppModel.makeClient(deviceID: DeviceIdentity.make(), pending: draft)
            let found: Server
            do { found = try await client.discover(address: addressToTry) }
            // Sent behind the system's question about the local network: once that is answered it is sent again.
            catch ClientError.network {
                guard await ServerSearch.allowedAfterAsking() else { throw ClientError.network }
                found = try await client.discover(address: addressToTry)
            }
            guard draft?.matches(serverURL: found.url.absoluteString) != false else { throw ClientError.unsafeStreamURL }
            pending = draft
            app.remember(found)
            server = found
        } catch ClientError.invalidAddress { self.error = Self.typeAnAddress }
        catch ClientError.unencrypted(let url) { insecure = url }
        catch ClientError.network { self.error = tr("Couldn't reach a server at that address. Check the address, and that the server is on.") }
        catch { self.error = error.localizedDescription }
    }

    private static var typeAnAddress: String { tr("Type your server's address, like jellyfin.example.com") }
}

extension Server: @retroactive Hashable, @retroactive Identifiable {
    public var id: URL { url }
    public func hash(into hasher: inout Hasher) { hasher.combine(url) }
}

/// Step 2: the Quick Connect code, on every device (AUTH-04): approving it on one already signed in beats typing a password.
/// "Use a password" leads to the server's viewers, or to the form where the server doesn't list them.
struct UserPickerView: View {
    let server: Server
    var pending: SignInHeaders? = nil
    /// A saved name that has to sign in again.
    var name: String? = nil
    var userID: String? = nil
    /// Nil until the server has said.
    @State private var quickConnect: Bool?
    @State private var usesPassword = false
    @State private var deviceID: String

    init(server: Server, pending: SignInHeaders? = nil, name: String? = nil, userID: String? = nil, deviceID: String = DeviceIdentity.make()) {
        self.server = server; self.pending = pending; self.name = name; self.userID = userID
        _deviceID = State(initialValue: deviceID)
    }

    var body: some View {
        Group {
            if quickConnect == false {
                password
            } else {
                QuickConnectView(server: server, deviceID: deviceID, pending: pending, name: name, userID: userID, ready: quickConnect == true) { usesPassword = true }
            }
        }
        .pageBackground()
        .navigationDestination(isPresented: $usesPassword) { password }
        .task {
            guard quickConnect == nil else { return }
            var codes = false
            // The code page says it, with the way on, before anybody types a password.
            do { codes = try await AppModel.makeClient(deviceID: deviceID, pending: pending).quickConnectEnabled(server: server) } catch ClientError.anotherServer { codes = true } catch {}
            // Left before the server answered: it is asked again on the way back.
            if !Task.isCancelled { quickConnect = codes }
        }
    }

    @ViewBuilder private var password: some View {
        if name == nil { ViewersPage(server: server, deviceID: deviceID, pending: pending) } else { form }
    }
    private var form: some View { PasswordView(server: server, username: name ?? "", deviceID: deviceID, pending: pending) }
}

/// The viewers a server lists; the form where it lists none.
private struct ViewersPage: View {
    let server: Server
    let deviceID: String
    let pending: SignInHeaders?
    @State private var users: [PublicUser]?
    @State private var chosen: String?
    @State private var asksPassword = false
    @Environment(\.dynamicTypeSize) private var textSize
    /// A long list keeps "Someone else" on the first screen until it is asked for.
    @State private var everyone = false

    var body: some View {
        Group {
            if let users, !users.isEmpty { faces(users) }
            else if users != nil { PasswordView(server: server, username: "", deviceID: deviceID, pending: pending) }
            else { ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity) }
        }
        .pageBackground()
        .navigationDestination(isPresented: $asksPassword) { PasswordView(server: server, username: chosen ?? "", deviceID: deviceID, pending: pending) }
        .task {
            guard users == nil else { return }
            let listed = await (try? AppModel.makeClient(deviceID: deviceID, pending: pending).publicUsers(server: server)) ?? []
            if !Task.isCancelled { users = listed }
        }
    }

    private func face(_ user: PublicUser) -> some View {
        FaceButton(name: user.name) { chosen = user.name; asksPassword = true } picture: {
            Face(viewer: Account(server: server, userId: user.id, username: user.name, accessToken: "", deviceID: deviceID), size: FaceButton<Face>.size, pending: pending)
        }
    }

    #if os(tvOS)
    private func faces(_ users: [PublicUser]) -> some View {
        SignInPage {
            VStack(alignment: .leading, spacing: 48) {
                VStack(alignment: .leading, spacing: 12) {
                    Text(tr("Who's watching?")).look(.pageName).accessibilityAddTraits(.isHeader)
                    Text(ServerLabels.spoken(server, all: [server])).look(.body).foregroundStyle(Theme.muted)
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 40) { ForEach(users) { face($0) } }.padding(.vertical, 40)
                }
                .scrollClipDisabled().focusSection().padding(.vertical, -40)
                Button(tr("Someone else")) { chosen = nil; asksPassword = true }.secondaryAction().focusSection()
            }
        }
    }
    #else
    private func faces(_ users: [PublicUser]) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                VStack(alignment: .leading, spacing: 8) {
                    Text(tr("Who's watching?")).look(.pageName).accessibilityAddTraits(.isHeader)
                    Text(ServerLabels.spoken(server, all: [server])).look(.button).foregroundStyle(Theme.muted)
                }
                LazyVGrid(columns: textSize.isAccessibilitySize ? [GridItem(.flexible())] : [GridItem(.adaptive(minimum: 104), spacing: 20)], alignment: .leading, spacing: 28) {
                    ForEach(everyone ? users : Array(users.prefix(9))) { face($0) }
                }
                if !everyone, users.count > 9 { Button(trn(users.count, "Show {n} user", "Show all {n} users", ["n": counted(users.count)])) { everyone = true }.look(.cardTitle).tint(Theme.text).frame(minHeight: 44) }
                Button { chosen = nil; asksPassword = true } label: { Text(tr("Someone else")).frame(maxWidth: .infinity) }.secondaryAction().frame(maxWidth: 480)
            }
            .frame(maxWidth: 900, alignment: .leading)
            .padding(.horizontal, Theme.gutter).padding(.vertical, 32)
            .frame(maxWidth: .infinity)
        }
    }
    #endif
}

/// Step 3a: username and password.
struct PasswordView: View {
    @EnvironmentObject private var app: AppModel
    let server: Server
    @State var username: String
    let deviceID: String
    var pending: SignInHeaders? = nil
    /// The name picked from the user list; nil when the viewer types one, so the field stays editable.
    private let pickedName: String?
    @State private var password = ""
    @State private var working = false
    @State private var error: String?
    @State private var replaced = false
    @FocusState private var field: Field?
    enum Field { case username, password }
    /// The server's name, or its address without the "https://".
    private var place: String {
        ServerLabels.spoken(server, all: [server])
    }

    init(server: Server, username: String, deviceID: String, pending: SignInHeaders? = nil) {
        self.pending = pending
        self.server = server
        self._username = State(initialValue: username)
        self.deviceID = deviceID
        self.pickedName = username.isEmpty ? nil : username
    }

    var body: some View {
        SignInPage(typing: true) {
            VStack(alignment: .leading, spacing: platformValue(tv: 24, touch: 12)) {
                Text(pickedName.map { tr("Sign in as {name}", ["name": $0]) } ?? tr("Sign in to {server}", ["server": place]))
                    .look(platformValue(tv: .pageName, touch: .rowHeading)).lineLimit(2).accessibilityAddTraits(.isHeader)
                if pickedName != nil { Text(place).look(.body).foregroundStyle(Theme.muted) }
                if pickedName == nil {
                    TextField(tr("Username"), text: $username)
                        .accessibilityLabel(tr("Username"))
                        .textContentType(.username)
                        .autocorrectionDisabled()
                        #if os(iOS)
                        .textInputAutocapitalization(.never)
                        .lookField(focused: field == .username)
                        #endif
                        .focused($field, equals: .username)
                        .submitLabel(.next)
                        .onSubmit { field = .password }
                }
                SecureField(tr("Password"), text: $password)
                    .accessibilityLabel(tr("Password"))
                    .textContentType(.password)
                    #if os(iOS)
                    .lookField(focused: field == .password)
                    #endif
                    .focused($field, equals: .password)
                    .submitLabel(.go)
                    .onSubmit { Task { await signIn() } }
                if let error {
                    Label(error, systemImage: "exclamationmark.triangle.fill").look(.body).foregroundStyle(Theme.warning)
                }
                Button { Task { await signIn() } } label: {
                    HStack(spacing: 10) {
                        if working { ProgressView().tint(Theme.onMain) }
                        Text(working ? tr("Signing in…") : tr("Sign in"))
                    }
                    .frame(maxWidth: platformValue(tv: 420, touch: .infinity))
                }
                .primaryAction()
                .disabled(username.nilIfBlank == nil || working)
                if replaced { ReplacedServer(server: server, pending: pending).padding(.top, platformValue(tv: 12, touch: 8)) }
            }
            .frame(maxWidth: 720, alignment: .leading)
        }
        .onAppear { field = username.isEmpty ? .username : .password }
    }

    private func signIn() async {
        guard let name = username.nilIfBlank, !working else { return }
        working = true; error = nil; replaced = false
        defer { working = false }
        do {
            let account = try await AppModel.makeClient(deviceID: deviceID, pending: pending).signIn(server: server, username: name, password: password)
            try HeaderStore.save(pending, server: account.server)
            app.signedIn(account)
        } catch ClientError.invalidCredentials {
            error = tr("That username and password didn't work. Check them and try again.")
        } catch ClientError.anotherServer {
            password = ""; replaced = true
            error = ClientError.anotherServer.localizedDescription
        } catch {
            self.error = error.localizedDescription
        }
    }
}

/// Step 3b: Quick Connect. The code is approved from another signed-in Jellyfin app.
struct QuickConnectView: View {
    @EnvironmentObject private var app: AppModel
    let server: Server
    let deviceID: String
    var pending: SignInHeaders? = nil
    /// Who is signing in again.
    var name: String? = nil
    var userID: String? = nil
    /// False until the server has said it takes codes.
    var ready = true
    var password: (() -> Void)? = nil
    /// Who approved the last code, when it wasn't the one signing in again.
    @State private var other: String?
    @State private var code: String?
    @State private var renewed = false
    @State private var error: String?
    @State private var replaced = false
    @State private var attempt = 0

    private var title: String { name.map { tr("Sign in as {name}", ["name": $0]) } ?? tr("Sign in") }
    /// Said only when there is something to say; a code on screen already says it is waiting.
    private var note: String? {
        if let other {
            if let name {
                return tr("{other} approved that code. Approve this one as {user}.", ["other": other, "user": name])
            }
            return tr("{other} approved that code. Approve this one as yourself.", ["other": other])
        }
        return renewed ? tr("The last code expired. This is a new one.") : nil
    }
    /// "432 286"
    private func figures(_ code: String) -> some View {
        Text(code.count == 6 ? "\(code.prefix(3)) \(code.suffix(3))" : code)
            .font(.system(size: platformValue(tv: 128, touch: 56), weight: .bold)).monospacedDigit()
            .foregroundStyle(Theme.text).lineLimit(1).minimumScaleFactor(0.6)
            .accessibilityLabel(tr("Code {code}", ["code": code.map(String.init).joined(separator: " ")]))
    }

    #if os(tvOS)
    /// The words and the code on the left, the square to scan on the right. The place of both is kept while the code is fetched.
    var body: some View {
        HStack(spacing: 96) {
            VStack(alignment: .leading, spacing: 24) {
                Text(title).look(.pageName).lineLimit(2).accessibilityAddTraits(.isHeader)
                if let error {
                    Text(replaced ? error : sentences([tr("This server gave no code."), error])).look(.body).foregroundStyle(Theme.warning)
                    if replaced { ReplacedServer(server: server, pending: pending) }
                } else {
                    // AUTH-05: one sentence, before the code, says where it goes.
                    Text(tr("Scan with your phone, or enter this code in Jellyfin under Quick Connect")).look(.body).foregroundStyle(Theme.muted)
                        .frame(maxWidth: 640, alignment: .leading)
                    Group { if let code { figures(code) } else { Color.clear } }.frame(height: 156, alignment: .leading)
                    if let note { Text(note).look(.body).foregroundStyle(Theme.muted) }
                }
                HStack(spacing: 24) {
                    if error != nil { Button(tr("Try again")) { error = nil; attempt += 1 }.primaryAction() }
                    if let password, !replaced { Button(tr("Use a password"), action: password).secondaryAction() }
                }
                .padding(.top, 8)
            }
            .frame(maxWidth: 860, alignment: .leading)
            Spacer(minLength: 0)
            if error == nil {
                let square = code.flatMap { QuickConnectApproval.approvalURL(serverURL: server.url.absoluteString, code: $0) }.flatMap(QRPicture.make)
                RoundedRectangle(cornerRadius: Theme.panelCorner, style: .continuous).fill(square == nil ? Theme.surface : .white)
                    .frame(width: 480, height: 480)
                    .overlay {
                        if let square {
                            Image(uiImage: square).interpolation(.none).resizable().frame(width: 432, height: 432)
                                .accessibilityLabel(tr("Scan to approve sign-in"))
                        }
                    }
            }
        }
        .padding(.leading, 192).padding(.trailing, 240)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .overlay(alignment: .topLeading) { Wordmark().padding(.leading, 192).padding(.top, 54) }
        .ignoresSafeArea()
        .background { PosterWall() }
        .task(id: Turn(ready: ready, attempt: attempt)) { if ready { await run() } }
    }
    #else
    @Environment(\.dynamicTypeSize) private var textSize
    private var whereItGoes: some View {
        Text(tr("Enter this code on a device that is signed in. In Pictureshow: Settings → Account → Add a device → Enter a Quick Connect code. In other Jellyfin apps: Quick Connect."))
            .look(.body).foregroundStyle(Theme.muted).multilineTextAlignment(.center)
    }

    var body: some View {
        SignInPage {
            VStack(spacing: 20) {
                Text(title).look(.pageName).multilineTextAlignment(.center).accessibilityAddTraits(.isHeader)
                if let error {
                    Text(replaced ? error : sentences([tr("This server gave no code."), error])).look(.body).foregroundStyle(Theme.warning).multilineTextAlignment(.center)
                    Button { self.error = nil; attempt += 1 } label: { Text(tr("Try again")).frame(maxWidth: .infinity) }.primaryAction()
                    if replaced { ReplacedServer(server: server, pending: pending).multilineTextAlignment(.center) }
                } else {
                    // AUTH-05: one sentence, before the code, says where it goes. In the largest letters it pushed the code off the screen.
                    if !textSize.isAccessibilitySize { whereItGoes }
                    Group { if let code { figures(code).textSelection(.enabled) } else { ProgressView() } }.frame(height: 72)
                    if textSize.isAccessibilitySize { whereItGoes }
                    if let note { Text(note).look(.body).foregroundStyle(Theme.muted).multilineTextAlignment(.center) }
                }
                if let password, !replaced { Button(action: password) { Text(tr("Use a password")).frame(maxWidth: .infinity) }.secondaryAction() }
            }
        }
        // The viewer is at another screen meanwhile; a sleeping phone would stop asking.
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
        .task(id: Turn(ready: ready, attempt: attempt)) { if ready { await run() } }
    }
    #endif
    private struct Turn: Equatable { let ready: Bool, attempt: Int }

    private func run() async {
        let client = AppModel.makeClient(deviceID: deviceID, pending: pending)
        error = nil; code = nil; replaced = false
        do {
            var state = try await client.initiateQuickConnect(server: server)
            code = state.code
            while !Task.isCancelled {
                try await Task.sleep(for: .seconds(3))
                let status: QuickConnectState
                do { status = try await client.quickConnectStatus(server: server, secret: state.secret) }
                catch ClientError.anotherServer { throw ClientError.anotherServer }
                catch where PlaybackReconnect.unanswered(error) { continue } // the code holds; the server is asked again
                catch ClientError.server(404) {
                    // The server forgets a code after some minutes.
                    state = try await client.initiateQuickConnect(server: server)
                    code = state.code; renewed = true; other = nil
                    AccessibilityNotification.Announcement(tr("The last code expired. The new code is {code}", ["code": state.code.map(String.init).joined(separator: " ")])).post()
                    continue
                }
                if status.authenticated {
                    let account = try await client.authenticateQuickConnect(server: server, secret: state.secret)
                    if let userID, account.userId != userID {
                        // Someone else's phone approved it. What is watched here would go to them, under this viewer's device.
                        try? await client.logout(account: account)
                        state = try await client.initiateQuickConnect(server: server)
                        code = state.code; other = account.username
                        AccessibilityNotification.Announcement(tr("{user} approved that code. The new code is {code}", ["user": account.username, "code": state.code.map(String.init).joined(separator: " ")])).post()
                        continue
                    }
                    try HeaderStore.save(pending, server: account.server)
                    app.signedIn(account)
                    return
                }
            }
        } catch is CancellationError {
        } catch {
            code = nil
            replaced = (error as? ClientError) == .anotherServer
            self.error = error.localizedDescription
        }
    }
}

/// AUTH-25: the way on when a saved server's address is another server's now. One set up again is a new one.
private struct ReplacedServer: View {
    @EnvironmentObject private var app: AppModel
    let server: Server
    let pending: SignInHeaders?
    @Environment(\.multilineTextAlignment) private var centered
    @State private var new: Server?
    @State private var looking = false
    @State private var error: String?

    var body: some View {
        VStack(alignment: .leading, spacing: platformValue(tv: 20, touch: 12)) {
            Text(tr("Did you reinstall your server? Add it as a new one.")).look(.body).foregroundStyle(Theme.muted).fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: platformValue(tv: nil, touch: .infinity), alignment: centered == .center ? .center : .leading)
            if let error { Text(error).look(.body).foregroundStyle(Theme.warning) }
            Button { Task { await add() } } label: { Text(tr("Add this server")).frame(maxWidth: platformValue(tv: nil, touch: .infinity)) }
                .secondaryAction().disabled(looking)
        }
        .navigationDestination(item: $new) { UserPickerView(server: $0, pending: pending) }
    }

    private func add() async {
        looking = true; error = nil
        defer { looking = false }
        do {
            // Without the old one's own access keys: they aren't this server's.
            let found = try await AppModel.makeClient(deviceID: DeviceIdentity.make()).discover(address: server.url.absoluteString)
            app.remember(found)
            new = found
        } catch { self.error = error.localizedDescription }
    }
}

/// Picks a value per platform without scattering `#if` through layout code.
let isTelevision = platformValue(tv: true, touch: false)
func platformValue<T>(tv: T, touch: T) -> T {
    #if os(tvOS)
    return tv
    #else
    return touch
    #endif
}

#if os(tvOS)
enum QRPicture {
    static func make(_ text: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        guard let output = filter.outputImage, let cg = CIContext().createCGImage(output, from: output.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
}
#endif
