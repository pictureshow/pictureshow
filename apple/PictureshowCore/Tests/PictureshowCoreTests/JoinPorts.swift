// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import CryptoKit
import Foundation
import XCTest
@testable import PictureshowCore

/// Executes spec/vectors/join-exchange.json (JOIN-04) against JoinExchange.
enum JoinPorts {
    typealias Object = [String: Any]

    static func run(_ suite: String, _ op: String, _ vector: Object, _ document: Object) async throws -> Any {
        let i = try XCTUnwrap(vector["input"] as? Object)
        func bytes(_ key: String) throws -> Data { try Data(hex: XCTUnwrap(i[key] as? String)) }
        switch op {
        case "map": return try Curve25519Map.point(bytes("bytes")).hex
        case "map-many":
            let seed = try bytes("seed"), count = try XCTUnwrap(i["count"] as? Int)
            var all = SHA256()
            for n in 0..<count { all.update(data: Curve25519Map.point(Data(SHA256.hash(data: seed + withUnsafeBytes(of: UInt32(n).bigEndian) { Data($0) })))) }
            return Data(all.finalize()).hex
        case "generator":
            let (secret, ci, sid) = try (bytes("secret"), bytes("ci"), bytes("sid"))
            return ["string": JoinExchange.generatorString(prs: secret, ci: ci, sid: sid).hex, "point": JoinExchange.generator(prs: secret, ci: ci, sid: sid).hex]
        case "multiply": return try outcome { try JoinExchange.multiply(bytes("scalar"), bytes("point")).hex }
        case "isk": return try JoinExchange.isk(sid: bytes("sid"), k: bytes("k"), ya: bytes("ya"), ada: bytes("ada"), yb: bytes("yb"), adb: bytes("adb")).hex
        case "exchange":
            let joiner = try side(.joiner, i), helper = try side(.helper, i)
            let ja = try joiner.finish(peerShare: helper.share), ha = try helper.finish(peerShare: joiner.share)
            var jl = try ja.confirm(peerTag: ha.tag), hl = try ha.confirm(peerTag: ja.tag)
            let messages = try XCTUnwrap(i["frames"] as? [String]).map { Data($0.utf8) }
            let up = try messages.map { try jl.seal($0) }, down = try messages.map { try hl.seal($0) }
            for (n, message) in messages.enumerated() {
                XCTAssertEqual(try hl.open(up[n]), message)
                XCTAssertThrowsError(try hl.open(up[n]), "A repeated frame")
                XCTAssertThrowsError(try jl.open(up[n]), "A frame sent back")
                XCTAssertEqual(try jl.open(down[n]), message)
            }
            return ["joinerShare": joiner.share.hex, "helperShare": helper.share.hex, "joinerTag": ja.tag.hex, "helperTag": ha.tag.hex,
                    "joinerFrames": up.map(\.hex), "helperFrames": down.map(\.hex)] as Object
        case "refused":
            let seen = try i.merging(XCTUnwrap(i["helperSees"] as? Object)) { $1 }
            let joiner = try side(.joiner, i), helper = try side(.helper, seen)
            let ja = try joiner.finish(peerShare: helper.share), ha = try helper.finish(peerShare: joiner.share)
            let first = try outcome { _ = try ja.confirm(peerTag: ha.tag); return "accepted" }, second = try outcome { _ = try ha.confirm(peerTag: ja.tag); return "accepted" }
            return first == second ? first : "\(first) \(second)"
        case "reflected":
            let joiner = try side(.joiner, i)
            return try outcome { _ = try joiner.finish(peerShare: joiner.share); return "accepted" }
        case "name": return JoinSession.clean(i["name"] as? String)
        default: throw NSError(domain: "Unknown join operation \(op)", code: 1)
        }
    }

    private static func outcome(_ work: () throws -> String) throws -> String {
        do { return try work() } catch let failure as JoinExchange.Failure { return "\(failure)" }
    }

    private static func side(_ role: JoinExchange.Role, _ i: Object) throws -> JoinExchange.Side {
        func text(_ key: String) throws -> String { try XCTUnwrap(i[key] as? String) }
        return try .init(role: role, secret: Data(hex: text("secret")), kind: XCTUnwrap(.init(rawValue: text("kind"))), app: text("app"), shownBy: XCTUnwrap(.init(rawValue: text("shownBy"))),
                         joinerNonce: Data(hex: text("joinerNonce")), helperNonce: Data(hex: text("helperNonce")),
                         joinerHello: Data(text("joinerHello").utf8), helperHello: Data(text("helperHello").utf8), scalar: Data(hex: text("\(role.rawValue)Scalar")))
    }
}

private extension Data {
    var hex: String { map { String(format: "%02x", $0) }.joined() }
    init(hex: String) throws {
        let digits = Array(hex)
        guard digits.count.isMultiple(of: 2) else { throw NSError(domain: "Odd hex", code: 1) }
        self = try Data(stride(from: 0, to: digits.count, by: 2).map { try XCTUnwrap(UInt8(String(digits[$0...$0 + 1]), radix: 16)) })
    }
}

extension SharedPorts {
    static let joinPorts = SharedPorts(
        run: JoinPorts.run,
        rows: """
        join-exchange.map-rfc9380-1|join-exchange/map
        join-exchange.map-rfc9380-2|join-exchange/map
        join-exchange.map-rfc9380-3|join-exchange/map
        join-exchange.map-rfc9380-4|join-exchange/map
        join-exchange.map-rfc9380-5|join-exchange/map
        join-exchange.map-rfc9380-6|join-exchange/map
        join-exchange.map-rfc9380-7|join-exchange/map
        join-exchange.map-rfc9380-8|join-exchange/map
        join-exchange.map-rfc9380-9|join-exchange/map
        join-exchange.map-rfc9380-10|join-exchange/map
        join-exchange.map-rfc9380-11|join-exchange/map
        join-exchange.map-rfc9380-12|join-exchange/map
        join-exchange.map-rfc9380-13|join-exchange/map
        join-exchange.map-rfc9380-14|join-exchange/map
        join-exchange.map-rfc9380-15|join-exchange/map
        join-exchange.map-zero|join-exchange/map
        join-exchange.map-one|join-exchange/map
        join-exchange.map-two|join-exchange/map
        join-exchange.map-p-minus-1|join-exchange/map
        join-exchange.map-p|join-exchange/map
        join-exchange.map-p-plus-1|join-exchange/map
        join-exchange.map-2-255-minus-1|join-exchange/map
        join-exchange.map-2-255|join-exchange/map
        join-exchange.map-2-256-minus-1|join-exchange/map
        join-exchange.map-half-p|join-exchange/map
        join-exchange.map-2-32-minus-1|join-exchange/map
        join-exchange.map-2-224|join-exchange/map
        join-exchange.map-2-256-minus-38|join-exchange/map
        join-exchange.map-many|join-exchange/map-many
        join-exchange.draft-generator|join-exchange/generator
        join-exchange.draft-multiply-a|join-exchange/multiply
        join-exchange.draft-multiply-b|join-exchange/multiply
        join-exchange.draft-multiply-k-a|join-exchange/multiply
        join-exchange.draft-multiply-k-b|join-exchange/multiply
        join-exchange.draft-isk|join-exchange/isk
        join-exchange.draft-low-order-u0|join-exchange/multiply
        join-exchange.draft-low-order-u1|join-exchange/multiply
        join-exchange.draft-low-order-u2|join-exchange/multiply
        join-exchange.draft-low-order-u3|join-exchange/multiply
        join-exchange.draft-low-order-u4|join-exchange/multiply
        join-exchange.draft-low-order-u5|join-exchange/multiply
        join-exchange.draft-low-order-u6|join-exchange/multiply
        join-exchange.draft-low-order-u7|join-exchange/multiply
        join-exchange.draft-low-order-u8|join-exchange/multiply
        join-exchange.draft-low-order-u9|join-exchange/multiply
        join-exchange.draft-low-order-ua|join-exchange/multiply
        join-exchange.draft-low-order-ub|join-exchange/multiply
        join-exchange.code-from-the-helper|join-exchange/exchange
        join-exchange.code-from-the-joiner|join-exchange/exchange
        join-exchange.qr|join-exchange/exchange
        join-exchange.only-zeros|join-exchange/exchange
        join-exchange.long-names|join-exchange/exchange
        join-exchange.refused-wrong-digit|join-exchange/refused
        join-exchange.refused-other-app|join-exchange/refused
        join-exchange.refused-code-taken-for-a-qr|join-exchange/refused
        join-exchange.refused-other-side-showing|join-exchange/refused
        join-exchange.refused-changed-name|join-exchange/refused
        join-exchange.refused-other-nonce|join-exchange/refused
        join-exchange.refused-own-share-sent-back|join-exchange/reflected
        join-exchange.name-plain|join-exchange/name
        join-exchange.name-lines-and-directions|join-exchange/name
        join-exchange.name-long|join-exchange/name
        join-exchange.name-accents|join-exchange/name
        join-exchange.name-emoji-in-the-cut|join-exchange/name
        join-exchange.name-tags|join-exchange/name
        join-exchange.name-nothing|join-exchange/name
        """
    )
}
