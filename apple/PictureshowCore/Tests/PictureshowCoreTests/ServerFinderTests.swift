// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

final class ServerFinderTests: XCTestCase {
    /// Anything on the network can answer, so an answer that isn't a plain web address is dropped.
    func testOnlyAPlainServerAnswerCounts() {
        func parse(_ text: String) -> FoundServer? { FoundServer.parse(Data(text.utf8)) }
        XCTAssertEqual(parse(#"{"Address":"http://192.0.2.10:8096","Id":"a","Name":"Home","EndpointAddress":null}"#)?.name, "Home")
        for bad in ["", "hello", #"{"Address":"http://192.0.2.10:8096","Id":" ","Name":"Home"}"#, #"{"Address":"ftp://192.0.2.10","Id":"a","Name":"Home"}"#,
                    #"{"Address":"http://viewer:secret@192.0.2.10","Id":"a","Name":"Home"}"#, #"{"Address":"javascript:alert(1)","Id":"a","Name":"Home"}"#] {
            XCTAssertNil(parse(bad), bad)
        }
    }

    func testAServerInAContainerIsAlsoTriedWhereItAnsweredFrom() {
        var server = FoundServer(id: "a", name: "Home", address: "http://172.18.0.2:8096/jellyfin")
        server.sender = "192.0.2.10"
        XCTAssertEqual(server.addresses, ["http://172.18.0.2:8096/jellyfin", "http://192.0.2.10:8096/jellyfin"])
    }

    func testALargeNetworkIsAskedOnlyNearTheDevice() {
        XCTAssertEqual(ServerFinder.neighbours([.init(address: 0xC000_020A, mask: 0xFFFF_FF00)]).count, 254)
        let near = ServerFinder.neighbours([.init(address: 0x0A01_020A, mask: 0xFF00_0000)])
        XCTAssertEqual([near.first, near.last], [0x0A01_0201, 0x0A01_02FE])
    }
}
