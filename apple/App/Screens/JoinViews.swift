// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(iOS)
import AVFoundation
import PictureshowCore
import SwiftUI

/// Six places to type a code in, three and three. It goes off with the sixth digit.
struct CodeField: View {
    @Binding var digits: String
    var disabled = false
    let done: (JoinSecret) -> Void
    @FocusState private var focused: Bool

    var body: some View {
        HStack(spacing: 8) {
            ForEach(0..<6, id: \.self) { place in
                Text(place < digits.count ? String(digits[digits.index(digits.startIndex, offsetBy: place)]) : " ")
                    .font(.system(size: 30, weight: .bold)).monospacedDigit().foregroundStyle(Theme.text)
                    .frame(maxWidth: 48, minHeight: 60)
                    .background(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous).fill(Theme.surface))
                    .overlay(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous)
                        .strokeBorder(focused && place == digits.count ? Theme.text : DesignTokens.fieldEdge, lineWidth: focused && place == digits.count ? 2 : 1))
                    .padding(.trailing, place == 2 ? 10 : 0)
            }
        }
        .environment(\.layoutDirection, .leftToRight)
        .opacity(disabled ? 0.5 : 1)
        .background {
            TextField("", text: $digits)
                // An iPad's number pad floats over the question or what was wrong with the last code, wherever they stand.
                .keyboardType(UIDevice.current.userInterfaceIdiom == .pad ? .numbersAndPunctuation : .numberPad).focused($focused).tint(.clear).foregroundStyle(.clear).disabled(disabled)
                .onChange(of: digits) { _, new in
                    let plain = String(new.compactMap(\.wholeNumberValue).filter { 0...9 ~= $0 }.prefix(6).map(String.init).joined())
                    if plain != new { digits = plain } else if let secret = JoinSecret(typed: plain) { done(secret) }
                }
                .accessibilityLabel(tr("Code, six digits"))
        }
        .contentShape(Rectangle())
        .onTapGesture { focused = true }
        .onAppear { focused = true }
        .onChange(of: disabled) { _, now in if !now { focused = true } }
    }
}

/// The new phone: the code on the television or computer, typed here.
struct JoinCodePage: View {
    @EnvironmentObject private var app: AppModel
    /// The one that was picked, and the connection to it: after a break the same device comes back on a new one.
    let helper: Joining.Helper
    @ObservedObject var joining: Joining
    @State private var line: Joining.Helper
    @Environment(\.dismiss) private var dismiss
    /// A phone on its side: the keyboard leaves room for the question, the boxes and one line.
    @Environment(\.verticalSizeClass) private var height
    private enum Stage: Equatable { case waiting, quiet, ready, checking, signingIn, ended(String) }
    @State private var stage: Stage = .waiting
    @State private var digits = ""
    @State private var note: String?
    @State private var mine = DeviceIdentity.make()
    /// Address and name came, the password is asked for.
    @State private var known: Known?
    @State private var asksPassword = false
    private struct Known { let server: Server, user: String, headers: SignInHeaders? }
    private var heading: String {
        let title = helper.device.title
        if stage == .quiet {
            return helper.device.sharesMyName
                ? tr("No code on the other {tv} yet", ["tv": title])
                : tr("No code on {tv} yet", ["tv": title])
        }
        if helper.device.sharesMyName {
            // For translators: the code is on the screen of {tv} and is typed here.
            return tr("Enter the code shown on the other {tv}", ["tv": title])
        }
        // For translators: the code is on the screen of {tv} and is typed here.
        return tr("Enter the code shown on {tv}", ["tv": title])
    }

    init(helper: Joining.Helper, joining: Joining) { self.helper = helper; self.joining = joining; _line = State(initialValue: helper) }

    var body: some View {
        ScrollingPage {
            VStack(spacing: height == .compact ? 12 : 24) {
                if height != .compact { Image(systemName: helper.device.symbol).font(.system(size: 48)).foregroundStyle(Theme.text).accessibilityHidden(true) }
                Text(heading).look(.pageName).multilineTextAlignment(.center).accessibilityAddTraits(.isHeader)
                switch stage {
                case .quiet:
                    Text(tr("Open Settings → Account → Add a device there.")).look(.body).foregroundStyle(Theme.muted).multilineTextAlignment(.center)
                    ProgressView()
                case .ended(let words):
                    Text(words).look(.body).foregroundStyle(Theme.warning).multilineTextAlignment(.center)
                    Button { dismiss() } label: { Text(tr("Back")).frame(maxWidth: .infinity) }.primaryAction()
                default:
                    CodeField(digits: $digits, disabled: stage != .ready) { enter($0) }
                    if stage == .signingIn, [.phone, .tablet].contains(helper.device.kind) {
                        Text(helper.device.sharesMyName
                             ? tr("Now tap “Let it in” on the other {device}.", ["device": helper.device.title])
                             : tr("Now tap “Let it in” on {device}.", ["device": helper.device.title])).look(.body).foregroundStyle(Theme.muted).multilineTextAlignment(.center)
                    }
                    if stage == .checking || stage == .signingIn { ProgressView() }
                    if joining.hasTwin(line) {
                        Text(tr("Another device here has the same name. If this one shows no code, go back and pick the other.")).look(.body).foregroundStyle(Theme.muted).multilineTextAlignment(.center)
                    }
                    if let note { WrongCode(note) }
                }
            }
            .frame(maxWidth: 480).padding(.horizontal, Theme.gutter).padding(.vertical, height == .compact ? 0 : 40).frame(maxWidth: .infinity)
        }
        .pageBackground()
        .navigationBarTitleDisplayMode(.inline)
        .task(id: line.id) { if stage == .waiting || stage == .quiet { await ask() } }
        .onChange(of: joining.helpers) { _, now in if !now.contains(line), stage == .waiting || stage == .quiet || stage == .ready { comeBack() } }
        .staysOn()
        .onDisappear { if !asksPassword { line.session.close() } }
        .alert(tr("Is this your server?"), isPresented: Binding(get: { known != nil && !asksPassword }, set: { _ in }), presenting: known) { _ in
            Button(tr("Yes, go on")) { asksPassword = true }
            Button(tr("No"), role: .cancel) { known = nil; dismiss() }
        } message: { known in Text(known.server.url.absoluteString) }
        // Back from the password goes to where the devices are: this code is used up.
        .onChange(of: asksPassword) { _, now in if now { joining.stop() } else { known = nil; dismiss() } }
        .navigationDestination(isPresented: $asksPassword) {
            if let known { PasswordView(server: known.server, username: known.user, deviceID: mine, pending: known.headers) }
        }
    }

    /// Has the other screen bring up its code, again and again while it can't.
    private func ask() async {
        do {
            while try await !line.session.askForCode() { stage = .quiet; try await Task.sleep(for: .seconds(2)) }
            stage = .ready
        } catch { if !Task.isCancelled { comeBack() } }
    }
    /// The other device went dark or left its page: it is waited for, and asked again once it's back.
    private func comeBack() {
        line.session.close()
        digits = ""; stage = .waiting
        if let again = joining.helpers.first(where: { $0.isAgain(line) }) { line = again; return }
        // Mostly it's back in a second or two; only then is there something to do over there.
        Task { try? await Task.sleep(for: .seconds(4)); if stage == .waiting, !joining.helpers.contains(line) { stage = .quiet } }
    }

    private func enter(_ secret: JoinSecret) {
        guard stage == .ready else { return }
        stage = .checking; note = nil
        Task {
            do {
                switch try await line.session.enter(secret) {
                case .wrong(let fresh):
                    digits = ""
                    note = fresh ? tr("That wasn't the code. There's a new one now.") : tr("That wasn't the code. Try again.")
                    UIAccessibility.post(notification: .announcement, argument: note)
                    await ask()
                case .proven:
                    stage = .signingIn
                    let id = mine
                    switch try await line.session.signIn(as: DeviceIdentity.called, client: { AppModel.makeClient(deviceID: id, pending: $0) }) {
                    case .signedIn(let account, let headers):
                        try HeaderStore.save(headers, server: account.server)
                        app.remember(account.server)
                        app.signedIn(account)
                    case .password(let server, let user, let headers):
                        app.remember(server)
                        known = Known(server: server, user: user, headers: headers)
                    }
                }
            } catch JoinSession.Failure.tooManyTries { stage = .ended(words(JoinSession.Failure.tooManyTries)) } catch {
                // Nothing was given away yet, so the other device may simply come back.
                if stage == .checking { comeBack() } else { stage = .ended(words(error)) }
            }
        }
    }
    private func words(_ error: Error) -> String {
        let title = helper.device.title, same = helper.device.sharesMyName
        switch error {
        case JoinSession.Failure.tooManyTries: return tr("That wasn't the code. Check that you picked the right screen.")
        case JoinSession.Failure.refused:
            // For translators: {device} is a product name such as iPhone or iPad.
            if same { return tr("This {device} wasn't let in on the other {other}.", ["device": UIDevice.current.model, "other": title]) }
            // For translators: {device} is a product name such as iPhone or iPad.
            return tr("This {device} wasn't let in on {other}.", ["device": UIDevice.current.model, "other": title])
        case JoinSession.ServerFailure.notReached:
            // For translators: {device} is a product name such as iPhone or iPad.
            return tr("This {device} can't reach your server. Check that both are on the same Wi-Fi.", ["device": UIDevice.current.model])
        case JoinSession.ServerFailure.approvedSomethingElse, JoinSession.ServerFailure.wrongPerson:
            if same { return tr("Something else answered instead of your server. You're not signed in. Look at your devices on the other {tv}.", ["tv": title]) }
            return tr("Something else answered instead of your server. You're not signed in. Look at your devices on {tv}.", ["tv": title])
        case is ClientError: return error.localizedDescription
        default:
            if same { return tr("The connection to the other {tv} broke off.", ["tv": title]) }
            return tr("The connection to {tv} broke off.", ["tv": title])
        }
    }
}

/// A viewer with a PIN types it before anything here can let a device in as them: they can be open without anyone having
/// typed it, and the new device wouldn't ask.
struct AddDevicePage: View {
    @EnvironmentObject private var app: AppModel
    let account: Account
    let client: JellyfinClient
    @Environment(\.scenePhase) private var phase
    /// Read by the phone's own camera. It goes with the PIN: a code never outlives the visit it came for.
    @State private var scanned: JoinTicket?
    @State private var known: Bool
    /// Nobody has touched it for five minutes.
    @State private var idle = false
    @State private var left: Date?

    /// [known]: the PIN was typed a moment ago, to get into the app with this code.
    init(account: Account, client: JellyfinClient, scanned: JoinTicket? = nil, known: Bool = false) {
        self.account = account; self.client = client
        _scanned = State(initialValue: scanned)
        _known = State(initialValue: known)
    }

    var body: some View {
        page
            // Whoever takes the phone up again types it again.
            .onChange(of: phase) { _, now in if now == .background { forget() } }
            .untouched { idle = $0; if $0 { forget() } }
            .onAppear { if let left, Date().timeIntervalSince(left) >= Untouched.limit { forget() } }
            .onDisappear { left = Date() }
            .modifier(WithoutBar())
    }

    private func forget() { known = false; scanned = nil }

    @ViewBuilder private var page: some View {
        if known || !app.hasPin(account) {
            AddDeviceView(account: account, client: client, headers: ServerHeaders.forRequest(account.server.url.absoluteString, byOrigin: HeaderStore.read()), idle: idle, scanned: scanned)
        } else {
            ScrollView {
                PinEntry(key: account.key, title: tr("Enter the PIN for {user}", ["user": account.username]), subtitle: tr("Then you can add a device."), onUnlocked: { known = true }) {}
                    .padding(.vertical, 32).padding(.horizontal, Theme.gutter).frame(maxWidth: .infinity)
            }
            .scrollBounceBehavior(.basedOnSize)
            .settingsTitle(tr("Add a device"))
            .pageBackground()
        }
    }
}

/// Tells when nobody has touched the app for five minutes while this page is up, and when somebody does again.
struct Untouched: ViewModifier {
    static let limit: TimeInterval = 300
    let changed: (Bool) -> Void
    func body(content: Content) -> some View {
        content.task {
            var was = false
            while !Task.isCancelled {
                let now = Date().timeIntervalSince(ViewerInput.shared.lastInput) >= Self.limit
                if now != was { was = now; changed(now) }
                try? await Task.sleep(for: .seconds(2))
            }
        }
    }
}
extension View { func untouched(_ changed: @escaping (Bool) -> Void) -> some View { modifier(Untouched(changed: changed)) } }

/// Settings → Account → Add a device: scan the new screen, pick it from the list, or read a new phone the code from here.
struct AddDeviceView: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var helping: Helping
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.verticalSizeClass) private var height
    let account: Account
    private let idle: Bool
    /// The first two minutes, while somebody opens Pictureshow on the new device.
    @State private var opened = true
    /// Nothing was found for a while.
    @State private var long = false
    @State private var camera = AVCaptureDevice.authorizationStatus(for: .video)
    @State private var digits = ""
    /// Already read, by the phone's own camera.
    @State private var scanned: JoinTicket?

    init(account: Account, client: JellyfinClient, headers: [CustomHeader], idle: Bool, scanned: JoinTicket? = nil) {
        self.account = account; self.idle = idle
        _scanned = State(initialValue: scanned)
        _helping = StateObject(wrappedValue: Helping(account: account, client: client, headers: headers))
    }

    var body: some View {
        ScrollingPage {
            VStack(alignment: .leading, spacing: 28) {
                switch helping.step {
                case .looking: looking
                case .showing(let device, let code):
                    centered(device.symbol, tr("{device} wants to join", ["device": device.title])) {
                        Text("\(code.prefix(3)) \(code.suffix(3))").font(.system(size: 64, weight: .bold)).monospacedDigit().foregroundStyle(Theme.text).lineLimit(1).minimumScaleFactor(0.6)
                            .accessibilityLabel(tr("Code {code}", ["code": code.map(String.init).joined(separator: " ")]))
                        words(tr("Type this there. For your own devices only: it can do everything you can."))
                        Button { helping.sendAway() } label: { Text(tr("Not now")).frame(maxWidth: .infinity) }.secondaryAction()
                    }
                case .typing(let device, let again):
                    let enterTitle = device.device.sharesMyName
                        // For translators: the code is on the screen of {tv} and is typed here.
                        ? tr("Enter the code shown on the other {tv}", ["tv": device.device.title])
                        // For translators: the code is on the screen of {tv} and is typed here.
                        : tr("Enter the code shown on {tv}", ["tv": device.device.title])
                    centered(device.device.symbol, enterTitle) {
                        CodeField(digits: $digits) { helping.enter($0); digits = "" }
                        if again { WrongCode(tr("That wasn't the code. Try again.")) }
                    }
                case .asking(let name, let kind):
                    centered(JoinDevice(kind: kind, name: name).symbol, tr("Let {device} in?", ["device": name])) {
                        words(tr("It signs in as {user} and can do everything you can. Only go on if you're looking at that screen.", ["user": account.username]))
                        if helping.givesHeaders { words(tr("It also gets the custom headers for your server.")) }
                        Button { helping.say(true) } label: { Text(tr("Let it in")).frame(maxWidth: .infinity) }.primaryAction()
                        Button { scanned = nil; helping.say(false) } label: { Text(tr("Not now")).frame(maxWidth: .infinity) }.secondaryAction()
                    }
                case .working: ProgressView().frame(maxWidth: .infinity, minHeight: 240)
                case .done(let text): centered("checkmark.circle.fill", text) { Button { scanned = nil; helping.back() } label: { Text(tr("Add another device")).frame(maxWidth: .infinity) }.secondaryAction() }
                case .failed(let text): centered("exclamationmark.triangle.fill", text.isEmpty ? tr("The connection broke off.") : text) { Button { helping.back(); useScanned() } label: { Text(tr("Try again")).frame(maxWidth: .infinity) }.primaryAction() }
                }
            }
            .frame(maxWidth: 480).padding(.horizontal, Theme.gutter).padding(.vertical, 28).frame(maxWidth: .infinity)
        }
        .settingsTitle(tr("Add a device"), back: !helping.handingOver)
        .pageBackground()
        // Back would look like stopping it, and after the yes nothing does.
        .navigationBarBackButtonHidden(helping.handingOver)
        .onAppear {
            helping.tell = { [app] in app.letInNotice = $0 }
            helping.start()
            if let scanned { helping.scan(scanned) }
        }
        .onChange(of: digits) { ViewerInput.shared.record() }
        .onDisappear { helping.stop() }
        // The system closes every door of an app that isn't on screen; the new device hears of it at once.
        .onChange(of: scenePhase) { _, phase in if phase == .background { scanned = nil; helping.stop() } else if phase == .active { helping.start() } }
        .task { opened = true; try? await Task.sleep(for: .seconds(120)); if !Task.isCancelled { opened = false } }
        .staysOn((opened || codeInUse) && !idle)
    }
    /// Somebody looks from one screen to the other.
    private var codeInUse: Bool { switch helping.step { case .showing, .typing: true; default: false } }

    /// Once more with the same code: the first time the system may still have been asking about the local network.
    private func useScanned() {
        guard let ticket = scanned else { return }
        scanned = nil
        helping.scan(ticket)
    }
    private var openSettings: some View {
        Button { if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) } } label: { Text(tr("Open Settings")).frame(maxWidth: .infinity) }.secondaryAction()
    }
    @ViewBuilder private var looking: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(tr("Open Pictureshow on the new device.")).look(.rowHeading)
            switch camera {
            case .authorized:
                QRCamera { text in
                    if let ticket = JoinTicket(text) { helping.scan(ticket) } else if text.hasPrefix("https://pictureshow.app/join") { helping.unreadable() }
                }
                    .aspectRatio(1, contentMode: .fit).clipShape(RoundedRectangle(cornerRadius: Theme.panelCorner, style: .continuous))
                    .accessibilityLabel(tr("Camera. Point it at the square code on the new device."))
            case .notDetermined:
                Button { Task { _ = await AVCaptureDevice.requestAccess(for: .video); camera = AVCaptureDevice.authorizationStatus(for: .video) } } label: { Text(tr("Scan its code")).frame(maxWidth: .infinity) }.primaryAction()
            default:
                words(tr("To scan the code on it, turn on Camera for Pictureshow in Settings."))
                if !helping.refused { openSettings }
            }
        }
        VStack(alignment: .leading, spacing: 12) {
            if helping.refused {
                words(tr("Pictureshow can't look around your network. Turn on Local Network for it in Settings."))
                openSettings
            } else if helping.found.isEmpty {
                HStack(spacing: 14) { ProgressView(); Text(tr("Looking for new devices at home…")).look(.body) }.frame(minHeight: 44)
                    .task { long = false; try? await Task.sleep(for: .seconds(10)); if !Task.isCancelled { long = true } }
                if long { words(tr("Nothing yet. Check that both devices are on the same Wi-Fi, and that Pictureshow is open on the new one.")) }
            } else {
                SectionHeader(title: tr("Or pick it here"))
                ForEach(helping.found) { new in
                    Button { helping.pick(new) } label: { SignInCard(symbol: new.device.symbol, name: new.device.title, line: tr("Wants to join")) }.buttonStyle(.plain)
                }
                if Set(helping.found.map(\.device)).count < helping.found.count { words(tr("Two devices here have the same name. If the code is wrong for one, pick the other.")) }
            }
        }
        VStack(spacing: 4) {
            NavigationLink(tr("Enter a Quick Connect code")) { QuickConnectApproveView(account: account, nearby: !helping.found.isEmpty).modifier(MiniPlayerClearance()).modifier(WithoutBar()) }.look(.button).tint(Theme.muted).frame(maxWidth: .infinity, minHeight: 44)
            words(tr("To type the code from its screen, pick it above.")).multilineTextAlignment(.center)
        }
    }
    private func words(_ text: String) -> some View { Text(text).look(.body).foregroundStyle(Theme.muted) }
    private func centered(_ symbol: String, _ title: String, @ViewBuilder _ more: () -> some View) -> some View {
        VStack(spacing: height == .compact ? 12 : 20) {
            if height != .compact { Image(systemName: symbol).font(.system(size: 48)).foregroundStyle(Theme.text).accessibilityHidden(true) }
            Text(title).look(.pageName).accessibilityAddTraits(.isHeader)
            more()
        }
        .multilineTextAlignment(.center).frame(maxWidth: .infinity).padding(.top, height == .compact ? 0 : 24)
    }
}

/// JOIN-04: the phone's own camera read a new screen's code and opened the app with it.
struct ScannedCodeSheet: ViewModifier {
    @EnvironmentObject private var app: AppModel
    @State private var open: AppModel.ScannedCode?

    func body(content: Content) -> some View {
        content
            // Behind the lock and after the film; by then the code may have run out.
            .onChange(of: app.shownPlayer == nil ? app.scanned?.id : nil, initial: true) { _, id in
                guard id != nil, let code = app.scanned else { return }
                app.scanned = nil
                if code.until > .now { open = code }
            }
            .sheet(item: $open) { code in
                if let account = app.account, let client = app.client {
                    NavigationStack {
                        AddDevicePage(account: account, client: client, scanned: code.ticket, known: code.locked)
                            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(tr("Close")) { open = nil } } }
                    }
                    .environmentObject(app)
                }
            }
    }
}
struct ScannedTooEarly: ViewModifier {
    @EnvironmentObject private var app: AppModel

    func body(content: Content) -> some View {
        // For translators: {device} is a product name such as iPhone or iPad.
        content.alert(tr("This {device} isn't signed in yet", ["device": UIDevice.current.model]), isPresented: Binding(get: { app.scanned != nil }, set: { if !$0 { app.scanned = nil } })) {
            Button(tr("OK"), role: .cancel) {}
        } message: { Text(tr("Sign in here first, then scan the code again. Or start on the new screen itself.")) }
    }
}

/// With large text it starts out under the keyboard.
private struct WrongCode: View {
    let words: String
    @Environment(\.pageScroll) private var page
    init(_ words: String) { self.words = words }
    var body: some View {
        // Not shown: scroll target identifier.
        Text(words).look(.body).foregroundStyle(Theme.warning).multilineTextAlignment(.center).id("wrong code")
            // Not shown: scroll target identifier.
            .task(id: words) { try? await Task.sleep(for: .milliseconds(300)); withAnimation { page?.scrollTo("wrong code", anchor: .bottom) } }
    }
}
private extension EnvironmentValues { @Entry var pageScroll: ScrollViewProxy? }
private struct ScrollingPage<Content: View>: View {
    @ViewBuilder let content: () -> Content
    var body: some View { ScrollViewReader { page in ScrollView { content() }.environment(\.pageScroll, page) } }
}

private extension View {
    /// Somebody is looking from one screen to another here: neither goes dark meanwhile.
    func staysOn(_ on: Bool = true) -> some View {
        onAppear { UIApplication.shared.isIdleTimerDisabled = on }.onChange(of: on) { _, on in UIApplication.shared.isIdleTimerDisabled = on }
            .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
    }
}

/// The camera, telling what the square codes it sees say.
private struct QRCamera: UIViewRepresentable {
    let seen: (String) -> Void
    func makeUIView(context: Context) -> Preview { Preview(seen: seen) }
    func updateUIView(_ view: Preview, context: Context) {}
    static func dismantleUIView(_ view: Preview, coordinator: ()) { view.stop() }

    final class Preview: UIView, AVCaptureMetadataOutputObjectsDelegate {
        private let session = AVCaptureSession(), queue = DispatchQueue(label: "app.pictureshow.camera"), seen: (String) -> Void
        private var last = ""
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
        init(seen: @escaping (String) -> Void) {
            self.seen = seen
            super.init(frame: .zero)
            backgroundColor = .black
            let layer = layer as! AVCaptureVideoPreviewLayer
            layer.session = session; layer.videoGravity = .resizeAspectFill
            guard let camera = AVCaptureDevice.default(for: .video), let input = try? AVCaptureDeviceInput(device: camera), session.canAddInput(input) else { return }
            session.addInput(input)
            let output = AVCaptureMetadataOutput()
            guard session.canAddOutput(output) else { return }
            session.addOutput(output)
            output.setMetadataObjectsDelegate(self, queue: .main)
            if output.availableMetadataObjectTypes.contains(.qr) { output.metadataObjectTypes = [.qr] }
            queue.async { [session] in session.startRunning() }
        }
        // Not shown: developer error.
        required init?(coder: NSCoder) { fatalError("Not from a storyboard") }
        func stop() { queue.async { [session] in session.stopRunning() } }
        func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput objects: [AVMetadataObject], from connection: AVCaptureConnection) {
            guard let text = (objects.first as? AVMetadataMachineReadableCodeObject)?.stringValue, text != last else { return }
            last = text
            seen(text)
        }
    }
}
#endif
