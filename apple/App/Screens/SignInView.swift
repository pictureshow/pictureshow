// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore
#if os(tvOS)
import CoreImage
import CoreImage.CIFilterBuiltins
#endif

/// Step 1: choose or type a server.
struct SignInFlowView: View {
    @EnvironmentObject private var app: AppModel
    var isAddingAccount = false
    @Environment(\.dismiss) private var dismiss
    @State private var address = ""
    @State private var pending: SignInHeaders?
    @State private var editingHeaders = false
    @State private var headers: [CustomHeader] = []
    @State private var field = ""
    @State private var value = ""
    @State private var connecting = false
    @State private var error: String?
    @State private var server: Server?
    @FocusState private var addressFocused: Bool

    var body: some View {
        ScrollView {
            columns
            .padding(.horizontal, Theme.gutter)
            .padding(.vertical, 40)
            .frame(maxWidth: .infinity)
        }
        .pageBackground()
        .navigationDestination(item: $server) { server in UserPickerView(server: server, pending: pending) }
        .toolbar {
            if isAddingAccount {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            }
        }
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        #endif
    }

    /// On a TV what is known stands on the left and the address on the right, all in view at once.
    @ViewBuilder private var columns: some View {
        #if os(tvOS)
        VStack(alignment: .leading, spacing: 48) {
            header
            HStack(alignment: .top, spacing: 96) {
                if knowsSomething {
                    VStack(alignment: .leading, spacing: 36) { known }.frame(maxWidth: 760, alignment: .leading).focusSection()
                }
                addressForm.frame(maxWidth: 760, alignment: .leading).focusSection()
            }
        }
        .frame(maxWidth: knowsSomething ? 1640 : 760, alignment: .leading)
        #else
        VStack(alignment: .leading, spacing: 28) {
            header
            known
            addressForm
        }
        .frame(maxWidth: 640, alignment: .leading)
        #endif
    }

    private var knowsSomething: Bool { !app.servers.isEmpty || (!app.accounts.isEmpty && !isAddingAccount) }
    @ViewBuilder private var known: some View {
        if !app.accounts.isEmpty && !isAddingAccount { savedAccounts }
        if !app.servers.isEmpty { rememberedServers }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 10) {
            Wordmark(size: platformValue(tv: 64, touch: 40))
            Text(isAddingAccount ? "Add an account" : "Watch your Jellyfin library.")
                .font(.title2.weight(.semibold))
        }
    }

    /// Every saved viewer. A signed-in one opens straight away; a signed-out one keeps its card (AUTH-10)
    /// and asks only for the password.
    private var savedAccounts: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionHeader(title: "Your accounts")
            ForEach(app.accounts, id: \.key) { account in
                Button { app.select(account) } label: {
                    HStack(spacing: 16) {
                        Image(systemName: "person.crop.circle").font(.title3).foregroundStyle(Theme.accent).frame(width: 36)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(account.username).font(.headline)
                            Text(account.isSignedIn ? ServerLabels.label(account.server, all: app.servers) : "\(ServerLabels.label(account.server, all: app.servers)) · Signed out · Sign in again").font(.caption).foregroundStyle(Theme.muted).lineLimit(2)
                        }
                        Spacer()
                        Image(systemName: "chevron.right").foregroundStyle(Theme.muted)
                    }
                    .padding(platformValue(tv: 20, touch: 14))
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous).fill(Theme.surface))
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .contextMenu {
                    if account.isSignedIn { Button("Sign out", role: .destructive) { app.signOut(account) } }
                    Button("Remove from this device", role: .destructive) { app.remove(account) }
                }
            }
        }
    }

    private var rememberedServers: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionHeader(title: "Your servers")
            ForEach(app.servers, id: \.url) { server in
                Button { self.server = server } label: {
                    HStack(spacing: 16) {
                        Image(systemName: "server.rack").font(.title3).foregroundStyle(Theme.accent).frame(width: 36)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(server.displayName(among: app.servers) ?? "Your server").font(.headline)
                            Text(server.url.absoluteString).font(.caption).foregroundStyle(Theme.muted).lineLimit(1)
                        }
                        Spacer()
                        Image(systemName: "chevron.right").foregroundStyle(Theme.muted)
                    }
                    .padding(16)
                    .frame(maxWidth: .infinity)
                    #if !os(tvOS)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Theme.surface))
                    #endif
                    .contentShape(Rectangle())
                }
                #if os(tvOS)
                .buttonStyle(.card)
                #else
                .buttonStyle(.plain)
                #endif
                .contextMenu {
                    Button(role: .destructive) { app.forget(server) } label: { Label("Forget server", systemImage: "trash") }
                }
            }
        }
    }

    @ViewBuilder private var problem: some View {
        if let error {
            Label(error, systemImage: "exclamationmark.triangle.fill")
                .font(.callout).foregroundStyle(Theme.warning)
                .accessibilityAddTraits(.isStaticText)
        }
    }

    private var addressForm: some View {
        VStack(alignment: .leading, spacing: 14) {
            SectionHeader(title: app.servers.isEmpty ? "Server address" : "Another server")
            #if os(iOS)
            // Above the field: below it the keyboard covers the words.
            problem
            #endif
            TextField("jellyfin.example.com", text: $address)
                .textContentType(.URL)
                #if os(iOS)
                .keyboardType(.URL)
                .textInputAutocapitalization(.never)
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.surface))
                #endif
                .autocorrectionDisabled()
                .focused($addressFocused)
                .submitLabel(.go)
                .onSubmit { Task { await connect() } }
                .accessibilityLabel("Server address")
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
                    if connecting { ProgressView().tint(Theme.onAccent) }
                    Text(connecting ? "Connecting…" : "Connect")
                }
                .frame(maxWidth: platformValue(tv: 420, touch: .infinity))
            }
            .primaryAction()
            .disabled(connecting)
            Button(editingHeaders ? "Hide headers" : headers.isEmpty ? "Custom headers" : "Custom headers (\(headers.count))") {
                editingHeaders.toggle()
            }
            #if os(tvOS)
            .buttonStyle(TVQuietStyle())
            #else
            .font(.subheadline).foregroundStyle(Theme.muted).frame(minHeight: 44)
            #endif
            if editingHeaders {
                Text("Sent only to this HTTPS server. Saved in Keychain when you sign in.").font(.footnote)
                ForEach(headers, id: \.name) { header in
                    Button("Remove \(header.name)", role: .destructive) { headers.removeAll { $0 == header } }
                }
                TextField("Header name", text: $field).autocorrectionDisabled()
                    #if os(iOS)
                    .textInputAutocapitalization(.never).textFieldStyle(.roundedBorder)
                    #endif
                SecureField("Header value", text: $value)
                    #if os(iOS)
                    .textFieldStyle(.roundedBorder)
                    #endif
                Button("Add header") {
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

    private func connect() async {
        guard !connecting else { return }
        guard let text = address.nilIfBlank else { error = Self.typeAnAddress; addressFocused = true; return }
        connecting = true; error = nil
        defer { connecting = false }
        do {
            let draft = ServerHeaders.pendingOrigins(text).first.flatMap { SignInHeaders(origin: $0, headers: headers) }
            guard headers.isEmpty || draft != nil else { self.error = "Use an HTTPS address for custom headers."; return }
            let addressToTry = draft != nil && !text.contains("://") ? "https://" + text : text
            let found = try await AppModel.makeClient(deviceID: DeviceIdentity.make(), pending: draft).discover(address: addressToTry)
            guard draft?.matches(serverURL: found.url.absoluteString) != false else { throw ClientError.unsafeStreamURL }
            pending = draft
            app.remember(found)
            server = found
        } catch ClientError.invalidAddress { self.error = Self.typeAnAddress }
        catch ClientError.network { self.error = "Couldn't reach a server at that address. Check the address, and that the server is on." }
        catch { self.error = error.localizedDescription }
    }

    private static let typeAnAddress = "Type your server's address, like jellyfin.example.com"
}

extension Server: @retroactive Hashable, @retroactive Identifiable {
    public var id: URL { url }
    public func hash(into hasher: inout Hasher) { hasher.combine(url) }
}

/// Step 2: who's watching on this server. A TV goes straight to the Quick Connect code (AUTH-04): approving it on a phone beats
/// typing a password with a remote. A phone lists the server's users, or asks for the name where the server doesn't list them.
struct UserPickerView: View {
    @EnvironmentObject private var app: AppModel
    let server: Server
    var pending: SignInHeaders? = nil
    /// A saved name that has to sign in again.
    var name: String? = nil
    var userID: String? = nil
    @State private var users: [PublicUser] = []
    /// Nil until the server has said.
    @State private var quickConnect: Bool?
    @State private var credentialsUser: String?
    @State private var showCredentials = false
    @State private var showCode = false
    /// A long list keeps the other ways in on the first screen until it is asked for.
    @State private var everyone = false
    @State private var deviceID: String

    init(server: Server, pending: SignInHeaders? = nil, name: String? = nil, userID: String? = nil, deviceID: String = DeviceIdentity.make()) {
        self.server = server; self.pending = pending; self.name = name; self.userID = userID
        _deviceID = State(initialValue: deviceID)
    }

    var body: some View {
        page
            .pageBackground()
            .navigationDestination(isPresented: $showCredentials) {
                PasswordView(server: server, username: credentialsUser ?? "", deviceID: deviceID, pending: pending)
            }
            .navigationDestination(isPresented: $showCode) { QuickConnectView(server: server, deviceID: deviceID, pending: pending) }
            .task {
                guard quickConnect == nil else { return }
                let client = AppModel.makeClient(deviceID: deviceID, pending: pending)
                async let users = try? client.publicUsers(server: server)
                async let offered = try? client.quickConnectEnabled(server: server)
                #if os(iOS)
                self.users = await users ?? []
                #endif
                quickConnect = await offered ?? false
            }
    }

    #if os(tvOS)
    @ViewBuilder private var page: some View {
        switch quickConnect {
        case false: PasswordView(server: server, username: name ?? "", deviceID: deviceID, pending: pending)
        case true: VStack(spacing: 0) { QuickConnectView(server: server, deviceID: deviceID, pending: pending, name: name, userID: userID); usePassword }.padding(.bottom, 60)
        default: VStack(spacing: 40) { ProgressView(); usePassword }.frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private var usePassword: some View {
        Button("Use a password") { credentialsUser = name; showCredentials = true }.secondaryAction()
    }
    #else
    @ViewBuilder private var page: some View {
        if quickConnect == nil {
            ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if users.isEmpty {
            PasswordView(server: server, username: "", deviceID: deviceID, pending: pending, quickConnect: quickConnect == true ? { showCode = true } : nil)
        } else {
            ScrollView {
                VStack(alignment: .leading, spacing: 28) {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Who's watching?").font(.largeTitle.weight(.bold)).accessibilityAddTraits(.isHeader)
                        Text(ServerLabels.label(server, all: [server])).font(.headline).foregroundStyle(Theme.muted)
                    }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: 20)], alignment: .leading, spacing: 28) {
                        ForEach(everyone ? users : Array(users.prefix(9))) { user in
                            Button { credentialsUser = user.name; showCredentials = true } label: { UserAvatar(server: server, user: user) }.buttonStyle(.plain)
                        }
                    }
                    if !everyone, users.count > 9 { Button("Show all \(users.count) users") { everyone = true }.font(.subheadline.weight(.semibold)).tint(Theme.accent).frame(minHeight: 44) }
                    VStack(spacing: 12) {
                        Button { credentialsUser = nil; showCredentials = true } label: { Text("Someone else").frame(maxWidth: .infinity) }.secondaryAction()
                        if quickConnect == true { Button { showCode = true } label: { Label("Use Quick Connect", systemImage: "qrcode").frame(maxWidth: .infinity) }.secondaryAction() }
                    }
                    .frame(maxWidth: 480)
                }
                .frame(maxWidth: 900, alignment: .leading)
                .padding(.horizontal, Theme.gutter).padding(.vertical, 32)
                .frame(maxWidth: .infinity)
            }
        }
    }
    #endif
}

struct UserAvatar: View {
    let server: Server
    let user: PublicUser
    var body: some View {
        VStack(spacing: 12) {
            ZStack {
                Circle().fill(Theme.surface)
                Text(String(user.name.prefix(1)).uppercased())
                    .font(.system(size: platformValue(tv: 72, touch: 36), weight: .semibold, design: .rounded))
                    .foregroundStyle(Theme.accent)
            }
            .frame(width: platformValue(tv: 180, touch: 84), height: platformValue(tv: 180, touch: 84))
            #if os(tvOS)
            .contentShape(.hoverEffect, Circle())
            .hoverEffect(.highlight)
            #endif
            Text(user.name).font(.callout.weight(.medium)).lineLimit(1)
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Sign in as \(user.name)")
    }
}

/// Step 3a: username and password.
struct PasswordView: View {
    @EnvironmentObject private var app: AppModel
    let server: Server
    @State var username: String
    let deviceID: String
    var pending: SignInHeaders? = nil
    /// Opens the Quick Connect code, where this form is the first thing a viewer sees.
    var quickConnect: (() -> Void)?
    /// The name picked from the user list; nil when the viewer types one, so the field stays editable.
    private let pickedName: String?
    @State private var password = ""
    @State private var working = false
    @State private var error: String?
    @FocusState private var field: Field?
    enum Field { case username, password }

    init(server: Server, username: String, deviceID: String, pending: SignInHeaders? = nil, quickConnect: (() -> Void)? = nil) {
        self.quickConnect = quickConnect
        self.pending = pending
        self.server = server
        self._username = State(initialValue: username)
        self.deviceID = deviceID
        self.pickedName = username.isEmpty ? nil : username
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text(pickedName.map { "Sign in as \($0)" } ?? "Sign in").font(.largeTitle.weight(.bold))
                Text(ServerLabels.label(server, all: [server])).font(.headline).foregroundStyle(Theme.muted)
                if pickedName == nil {
                    TextField("Username", text: $username)
                        .accessibilityLabel("Username")
                        .textContentType(.username)
                        .autocorrectionDisabled()
                        #if os(iOS)
                        .textInputAutocapitalization(.never)
                        .padding(14).background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.surface))
                        #endif
                        .focused($field, equals: .username)
                        .submitLabel(.next)
                        .onSubmit { field = .password }
                }
                SecureField("Password", text: $password)
                    .accessibilityLabel("Password")
                    .textContentType(.password)
                    #if os(iOS)
                    .padding(14).background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.surface))
                    #endif
                    .focused($field, equals: .password)
                    .submitLabel(.go)
                    .onSubmit { Task { await signIn() } }
                if let error {
                    Label(error, systemImage: "exclamationmark.triangle.fill").font(.callout).foregroundStyle(Theme.warning)
                }
                Button { Task { await signIn() } } label: {
                    HStack(spacing: 10) {
                        if working { ProgressView().tint(Theme.onAccent) }
                        Text(working ? "Signing in…" : "Sign in")
                    }
                    .frame(maxWidth: platformValue(tv: 420, touch: .infinity))
                }
                .primaryAction()
                .disabled(username.nilIfBlank == nil || working)
                if let quickConnect {
                    Button(action: quickConnect) { Label("Use Quick Connect", systemImage: "qrcode").frame(maxWidth: platformValue(tv: 420, touch: .infinity)) }
                        .secondaryAction()
                }
            }
            .frame(maxWidth: 640, alignment: .leading)
            .padding(.horizontal, Theme.gutter).padding(.vertical, 32)
            .frame(maxWidth: .infinity)
        }
        .pageBackground()
        .onAppear { field = username.isEmpty ? .username : .password }
    }

    private func signIn() async {
        guard let name = username.nilIfBlank, !working else { return }
        working = true; error = nil
        defer { working = false }
        do {
            let account = try await AppModel.makeClient(deviceID: deviceID, pending: pending).signIn(server: server, username: name, password: password)
            try HeaderStore.save(pending, server: account.server)
            app.signedIn(account)
        } catch ClientError.invalidCredentials {
            error = "That username and password didn't work. Check them and try again."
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
    /// Who approved the last code, when it wasn't the one signing in again.
    @State private var other: String?
    @State private var code: String?
    @State private var renewed = false
    @State private var error: String?

    var body: some View {
        VStack(spacing: 28) {
            Text(name.map { "Sign in as \($0)" } ?? "Quick Connect").font(.largeTitle.weight(.bold)).accessibilityAddTraits(.isHeader)
            if let code {
                // AUTH-05: one sentence, before the code, says where it goes. On a TV the picture beside it does most of that.
                Text(platformValue(
                    tv: "Scan the QR code with your phone, or open Quick Connect in a signed-in Jellyfin app and enter:",
                    touch: "On another device signed in to this server, open Pictureshow → Settings → Account → Approve a TV sign-in, or Settings → Quick Connect in another Jellyfin app, and enter this code."))
                    .font(.body).multilineTextAlignment(.center).frame(maxWidth: platformValue(tv: 1400, touch: 640))
                HStack(spacing: 48) {
                    #if os(tvOS)
                    if let url = QuickConnectApproval.approvalURL(serverURL: server.url.absoluteString, code: code),
                       let image = qr(url) {
                        Image(uiImage: image).interpolation(.none).resizable().frame(width: 240, height: 240)
                            .padding(24).background(.white).accessibilityLabel("Scan to approve sign-in")
                    }
                    #endif
                    Text(code.map(String.init).joined(separator: " "))
                    .font(.system(size: platformValue(tv: 120, touch: 56), weight: .bold, design: .rounded))
                    .monospacedDigit()
                    .foregroundStyle(Theme.accent)
                    .accessibilityLabel("Code \(code.map(String.init).joined(separator: " "))")
                    #if os(iOS)
                    .textSelection(.enabled)
                    #endif
                }
                ProgressView().padding(.top, 8)
                Text(other.map { "\($0) approved that code. Approve this one as \(name ?? "yourself")." } ?? (renewed ? "The last code expired. This is a new one." : "Waiting for approval…")).font(.callout).foregroundStyle(Theme.muted)
            } else if let error {
                MessageView(symbol: "exclamationmark.triangle", title: "Quick Connect isn't available", message: error)
            } else {
                ProgressView()
            }
        }
        .padding(Theme.gutter)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .pageBackground()
        .task { await run() }
    }

    #if os(tvOS)
    private func qr(_ url: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(url.utf8)
        guard let output = filter.outputImage, let cg = CIContext().createCGImage(output, from: output.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
    #endif

    private func run() async {
        let client = AppModel.makeClient(deviceID: deviceID, pending: pending)
        do {
            var state = try await client.initiateQuickConnect(server: server)
            code = state.code
            while !Task.isCancelled {
                try await Task.sleep(for: .seconds(3))
                let status: QuickConnectState
                do { status = try await client.quickConnectStatus(server: server, secret: state.secret) }
                catch where PlaybackReconnect.unanswered(error) { continue } // the code holds; the server is asked again
                catch ClientError.server(404) {
                    // The server forgets a code after some minutes.
                    state = try await client.initiateQuickConnect(server: server)
                    code = state.code; renewed = true; other = nil
                    AccessibilityNotification.Announcement("The last code expired. The new code is \(state.code.map(String.init).joined(separator: " "))").post()
                    continue
                }
                if status.authenticated {
                    let account = try await client.authenticateQuickConnect(server: server, secret: state.secret)
                    if let userID, account.userId != userID {
                        // Someone else's phone approved it. What is watched here would go to them, under this viewer's device.
                        try? await client.logout(account: account)
                        state = try await client.initiateQuickConnect(server: server)
                        code = state.code; other = account.username
                        AccessibilityNotification.Announcement("\(account.username) approved that code. The new code is \(state.code.map(String.init).joined(separator: " "))").post()
                        continue
                    }
                    try HeaderStore.save(pending, server: account.server)
                    app.signedIn(account)
                    return
                }
            }
        } catch is CancellationError {
        } catch {
            self.error = error.localizedDescription
        }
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
