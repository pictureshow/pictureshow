// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Darwin
import Foundation

/// A Jellyfin server that answered on this network. Anything on the network can answer, so nothing secret goes to it: no
/// custom header, no password the viewer didn't decide to send there (AUTH-21).
public struct FoundServer: Decodable, Hashable, Identifiable, Sendable {
    public let id, name, address: String
    /// Where the answer came from. A server in a container often names an address only it can reach.
    public internal(set) var sender: String?
    enum CodingKeys: String, CodingKey { case id = "Id", name = "Name", address = "Address" }
    public init(id: String, name: String, address: String) { self.id = id; self.name = name; self.address = address }

    /// One answer, as Kotlin's `DiscoveryReplies.parse`; nil for anything that isn't a server with a plain web address.
    public static func parse(_ data: Data) -> FoundServer? {
        guard let found = try? JSONDecoder().decode(FoundServer.self, from: data), !found.id.trimmingCharacters(in: .whitespaces).isEmpty,
              let url = URLComponents(string: found.address), ["http", "https"].contains(url.scheme?.lowercased()),
              url.host?.isEmpty == false, url.user == nil, url.password == nil else { return nil }
        return found
    }

    /// Where to try it, best first: the address it gave, then the one it answered from.
    public var addresses: [String] {
        guard let sender, sender != host, var url = URLComponents(string: address) else { return [address] }
        url.scheme = "http"; url.host = sender
        if url.port == nil { url.port = 8096 }
        return [address] + [url.string].compactMap { $0 }
    }

    public var host: String { URLComponents(string: address)?.host ?? address }
    public var isNamed: Bool {
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        return !name.isEmpty && !ServerLabels.isMachineName(name)
    }
    /// AUTH-22: "Home", or for a server nobody named its address without scheme and port; two of those at one host keep the port.
    public func title(among all: [FoundServer]) -> String {
        if isNamed { return name.trimmingCharacters(in: .whitespacesAndNewlines) }
        let shared = all.contains { $0.id != id && !$0.isNamed && $0.host.caseInsensitiveCompare(host) == .orderedSame }
        guard shared else { return host }
        let bare = address.trimmingCharacters(in: .whitespaces)
        return (bare.range(of: "://").map { String(bare[$0.upperBound...]) } ?? bare).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
    }
    /// The same in one line: "Home · http://…".
    public func label(among all: [FoundServer]) -> String { isNamed ? "\(title(among: all)) · \(address)" : title(among: all) }
}

extension ServerFinder {
    /// AUTH-01: what the server page offers, in order: `used` before `found`. `start` counts through both; -1 is "Type an address".
    public struct Choices: Equatable, Sendable {
        public let used: [Server]
        public let found: [FoundServer]
        public let start: Int
        public init(used: [Server], found: [FoundServer], start: Int) {
            self.used = used; self.found = found; self.start = start
        }
    }

    /// AUTH-01: a server this device already knows stands once, under its own name and at the address it was used at.
    /// The last server comes first to hand, else the first one used, else the first one found.
    public static func choices(remembered: [Server], last: Server?, discovered: [FoundServer]) -> Choices {
        let known = Set(remembered.map(\.id))
        var seen = Set<String>()
        let found = discovered.filter { !known.contains($0.id) && seen.insert($0.id).inserted }
        let start: Int
        if !remembered.isEmpty {
            start = last.flatMap { target in remembered.firstIndex { $0.id == target.id && $0.url == target.url } } ?? 0
        } else if !found.isEmpty {
            start = 0
        } else {
            start = -1
        }
        return Choices(used: remembered, found: found, start: start)
    }
}

/// Finds Jellyfin servers on the device's own network by asking each address in turn (AUTH-02). Asking everybody at once needs a
/// permission Apple grants per app; asking one by one needs only the viewer's.
public enum ServerFinder {
    public enum Event: Equatable, Sendable {
        /// The question went out.
        case asking
        case found(FoundServer)
        /// The viewer said no to looking on the network, or hasn't answered yet.
        case refused
        /// No Wi-Fi and no cable.
        case offNetwork
    }

    static let port: UInt16 = 7359
    private static let question = Array("Who is JellyfinServer?".utf8)

    /// Ends after `seconds`. A server is reported once, when it first answers.
    public static func look(for seconds: Double = 3) -> AsyncStream<Event> { look(for: seconds, port: port, hosts: nil) }

    /// False while the viewer hasn't let the app onto the local network. The system doesn't say so in any other way.
    public static func allowed() async -> Bool {
        for await event in look() { return event != .refused }
        return true
    }

    static func look(for seconds: Double, port: UInt16, hosts given: [UInt32]?) -> AsyncStream<Event> {
        AsyncStream { out in
            let task = Task.detached(priority: .userInitiated) {
                await ask(given ?? neighbours(networks()), port: port, seconds: seconds, tell: { out.yield($0) })
                out.finish()
            }
            out.onTermination = { _ in task.cancel() }
        }
    }

    private static func ask(_ hosts: [UInt32], port: UInt16, seconds: Double, tell: (Event) -> Void) async {
        guard !hosts.isEmpty else { return tell(.offNetwork) }
        let line = socket(AF_INET, SOCK_DGRAM, 0)
        guard line >= 0 else { return }
        defer { close(line) }
        _ = fcntl(line, F_SETFL, O_NONBLOCK)
        var seen = Set<String>()
        func listen() {
            var buffer = [UInt8](repeating: 0, count: 8192)
            while true {
                var from = sockaddr_in(), size = socklen_t(MemoryLayout<sockaddr_in>.size)
                let count = withUnsafeMutablePointer(to: &from) {
                    $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { recvfrom(line, &buffer, buffer.count, 0, $0, &size) }
                }
                guard count > 0 else { return }
                guard var server = FoundServer.parse(Data(buffer[0..<count])), seen.insert(server.id).inserted else { continue }
                server.sender = dotted(UInt32(bigEndian: from.sin_addr.s_addr))
                tell(.found(server))
            }
        }
        let clock = ContinuousClock(), end = clock.now + .seconds(seconds), rounds = 2
        for round in 1...rounds {
            var refused = 0
            for (place, host) in hosts.enumerated() {
                if !send(host, port: port, on: line) { refused += 1 }
                // A few at a time: a burst would push its own first questions out of the queue.
                if place % 16 == 15 {
                    try? await Task.sleep(for: .milliseconds(15))
                    if Task.isCancelled { return }
                    listen()
                }
            }
            if round == 1 {
                if refused * 10 > hosts.count * 9 { return tell(.refused) }
                tell(.asking)
            }
            let until = round == rounds ? end : end - .seconds(seconds / 2)
            while clock.now < until {
                try? await Task.sleep(for: .milliseconds(40))
                if Task.isCancelled { return }
                listen()
            }
        }
    }

    /// False when the system wouldn't let it leave the device.
    private static func send(_ host: UInt32, port: UInt16, on line: Int32) -> Bool {
        var to = sockaddr_in()
        to.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        to.sin_family = sa_family_t(AF_INET)
        to.sin_port = port.bigEndian
        to.sin_addr.s_addr = host.bigEndian
        let sent = withUnsafePointer(to: &to) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { sendto(line, question, question.count, 0, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) }
        }
        return sent >= 0 || (errno != EHOSTUNREACH && errno != EPERM)
    }

    private static func dotted(_ host: UInt32) -> String { [24, 16, 8, 0].map { String(host >> $0 & 255) }.joined(separator: ".") }

    struct Network: Equatable { let address, mask: UInt32 }

    /// Every address of these networks. A network too large to ask whole is asked near the device.
    static func neighbours(_ networks: [Network]) -> [UInt32] {
        var hosts: [UInt32] = [], seen = Set<UInt32>()
        for network in networks {
            let mask = network.mask.nonzeroBitCount < 22 ? 0xffff_ff00 : network.mask
            let first = network.address & mask, last = first | ~mask
            guard last - first >= 2 else { continue }
            for host in first + 1..<last where seen.insert(host).inserted { hosts.append(host) }
        }
        return hosts
    }

    /// Wi-Fi and cable; never the mobile network, a VPN or an address the device gave itself.
    private static func networks() -> [Network] {
        var list: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&list) == 0 else { return [] }
        defer { freeifaddrs(list) }
        func value(_ address: UnsafeMutablePointer<sockaddr>) -> UInt32 {
            address.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { UInt32(bigEndian: $0.pointee.sin_addr.s_addr) }
        }
        return sequence(first: list, next: { $0?.pointee.ifa_next }).compactMap { entry -> Network? in
            guard let entry = entry?.pointee, let address = entry.ifa_addr, let mask = entry.ifa_netmask, address.pointee.sa_family == UInt8(AF_INET),
                  entry.ifa_flags & UInt32(IFF_UP) != 0, String(cString: entry.ifa_name).hasPrefix("en") else { return nil }
            let own = value(address)
            return own >> 16 == 0xa9fe ? nil : Network(address: own, mask: value(mask))
        }
    }
}
