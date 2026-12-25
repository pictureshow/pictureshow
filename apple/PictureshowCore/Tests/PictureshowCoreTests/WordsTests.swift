// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

/// spec/words/cases.json: the same answers on every platform.
final class WordsTests: XCTestCase {
    override func tearDown() {
        Words.use(Words.english)
        super.tearDown()
    }

    func testEveryCase() throws {
        let spec = try loadSpec()
        let files = try XCTUnwrap(spec["files"] as? [String: String])
        let cases = try XCTUnwrap(spec["cases"] as? [[String: Any]])
        var ids = Set<String>()
        XCTAssertGreaterThan(cases.count, 50)

        var ran = 0
        var wrong: [String] = []
        for entry in cases {
            let id = try XCTUnwrap(entry["id"] as? String)
            XCTAssertTrue(ids.insert(id).inserted, "Duplicate case id \(id)")
            let operation = try XCTUnwrap(entry["operation"] as? String, id)
            let input = try XCTUnwrap(entry["input"] as? [String: Any], id)
            guard let rawExpected = entry["expected"] else {
                XCTFail("Missing expected for \(id)")
                continue
            }
            let expected: String?
            if rawExpected is NSNull {
                expected = nil
            } else if let text = rawExpected as? String {
                expected = text
            } else {
                XCTFail("Expected must be a string or null for \(id)")
                continue
            }

            let actual = try answer(operation: operation, input: input, files: files)
            ran += 1
            if actual != expected {
                wrong.append("\(id): expected \(expected ?? "nil"), got \(actual ?? "nil")")
            }
        }

        XCTAssertEqual(ran, cases.count)
        XCTAssertEqual(wrong, [])
    }

    /// A word at least a third longer than English finds what a long language would cut off.
    func testTheTestLanguageLengthensEveryWord() {
        Words.use(Words.test)
        let sample = "Clears out shows you gave up on. TV, HDR and 5.1"
        let full = tr(sample)
        XCTAssertTrue(full.hasPrefix("⟦") && full.hasSuffix("⟧"), full)
        let said = String(full.dropFirst().dropLast()).split(separator: " ").map(String.init)
        let plain = sample.split(separator: " ").map(String.init)
        XCTAssertEqual(plain.count, said.count)
        for (before, after) in zip(plain, said) {
            XCTAssertTrue(after.count * 3 >= before.count * 4 - 3, "\(before) became \(after)")
        }
    }

    /// Lists and numbers follow the language too, and a count can bring its own way of writing the number.
    func testListsAndNumbersAreWrittenAsTheLanguageDoes() {
        XCTAssertEqual(["", "A", "A and B", "A, B and C"], (0...3).map { listed(Array(["A", "B", "C"].prefix($0))) })
        XCTAssertEqual("1,234 shows", trn(1_234, "{n} show", "{n} shows", ["n": counted(1_234)]))
        Words.use(
            "de",
            file: "msgid \"{some} and {last}\"\nmsgstr \"{some} und {last}\"\n"
        )
        XCTAssertEqual("A, B und C", listed(["A", "B", "C"]))
        XCTAssertEqual(["1.234", "7,5", "2,00"], [counted(1_234), decimal(7.5, places: 2), decimal(2.0, places: 2, fixed: true)])
    }

    /// A broken rule in a file falls back to counting as English does, and never to nothing.
    func testABrokenPluralRuleCountsLikeEnglish() {
        Words.use(
            "xx",
            file: "msgid \"\"\nmsgstr \"Plural-Forms: nplurals=2; plural=n===;\\n\"\n\n" +
                "msgid \"{n} show\"\nmsgid_plural \"{n} shows\"\nmsgstr[0] \"{n} a\"\nmsgstr[1] \"{n} b\"\n"
        )
        XCTAssertEqual(["0 b", "1 a", "2 b"], (0...2).map { trn($0, "{n} show", "{n} shows") })
    }

    func testCRLFLineEndingsInPOFile() {
        let crlf = [
            "msgid \"\"",
            "msgstr \"\"",
            "\"Language: pl\\n\"",
            "\"Plural-Forms: nplurals=3; plural=(n==1 ? 0 : n%10>=2 && n%10<=4 && (n%100<10 || n%100>=20) ? 1 : 2);\\n\"",
            "",
            "msgid \"Edit Home\"",
            "msgstr \"Edytuj\"",
            "",
            "msgid \"{n} episode\"",
            "msgid_plural \"{n} episodes\"",
            "msgstr[0] \"{n} odcinek\"",
            "msgstr[1] \"{n} odcinki\"",
            "msgstr[2] \"{n} odcinków\"",
            ""
        ].joined(separator: "\r\n")
        Words.use("pl", file: crlf)
        XCTAssertEqual("Edytuj", tr("Edit Home"))
        XCTAssertEqual("1 odcinek", trn(1, "{n} episode", "{n} episodes"))
        XCTAssertEqual("2 odcinki", trn(2, "{n} episode", "{n} episodes"))
        XCTAssertEqual("5 odcinków", trn(5, "{n} episode", "{n} episodes"))
    }

    func testHelpersAndRightToLeftTestLanguage() {
        XCTAssertEqual("AC-3, E-AC-3, DTS", commas(["AC-3", "E-AC-3", "DTS"]))
        XCTAssertEqual("First. Second.", sentences(["First.", "Second."]))
        XCTAssertEqual("1.3", decimal(1.25, places: 1))
        XCTAssertEqual("Signed in as Ana on Den", tr("Signed in as {user} on {server}", ["user": "Ana", "server": "Den"]))

        Words.use("es", file: "msgctxt \"before an i sound\"\nmsgid \"{some} and {last}\"\nmsgstr \"{some} e {last}\"\n")
        XCTAssertEqual("francés e inglés", listed(["francés", "inglés"]))
        XCTAssertEqual("oro and hierro", listed(["oro", "hierro"]))

        Words.use(Words.test)
        XCTAssertTrue(Words.isTest)
        XCTAssertFalse(Words.rightToLeft)
        // Composed, decomposed and multi-scalar characters stay whole in the test language.
        XCTAssertEqual("⟦Cáááfé⟧", Words.given("Cafe\u{0301}"))
        XCTAssertEqual("⟦Híí \u{1F1FA}\u{1F1F8}⟧", Words.given("Hi \u{1F1FA}\u{1F1F8}"))

        Words.use(Words.testRightToLeft)
        XCTAssertTrue(Words.isTest)
        XCTAssertTrue(Words.rightToLeft)
        XCTAssertEqual("⟦\u{202E}Ééédít\u{202C}⟧", Words.given("Edit"))
    }

    private func loadSpec() throws -> [String: Any] {
        let root: URL
        if let path = ProcessInfo.processInfo.environment["PICTURESHOW_SPEC_DIR"] {
            root = URL(fileURLWithPath: path)
        } else {
            var path = URL(fileURLWithPath: #filePath)
            for _ in 0..<5 { path.deleteLastPathComponent() }
            root = path.appendingPathComponent("spec")
        }
        let data = try Data(contentsOf: root.appendingPathComponent("words/cases.json"))
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func answer(operation: String, input: [String: Any], files: [String: String]) throws -> String? {
        if let language = input["language"] as? String {
            Words.use(language, file: files[language])
        }
        switch operation {
        case "say":
            let text = try XCTUnwrap(input["text"] as? String)
            let context = input["context"] as? String
            let rawValues = input["values"] as? [String: Any] ?? [:]
            let values: [(String, Any)] = rawValues.map { key, value in
                (key, value as? String ?? String(describing: value))
            }
            return Words.say(context, text, values)

        case "count":
            let count = try XCTUnwrap(input["count"] as? Int)
            let one = try XCTUnwrap(input["one"] as? String)
            let other = try XCTUnwrap(input["other"] as? String)
            return trn(count, one, other)

        case "pick":
            let wanted = try XCTUnwrap(input["wanted"] as? [String])
            let spoken = try XCTUnwrap(input["spoken"] as? [String])
            return Words.pick(wanted, from: spoken)

        default:
            XCTFail("Unknown operation \(operation)")
            throw NSError(domain: "WordsTests", code: 1, userInfo: [NSLocalizedDescriptionKey: "Unknown operation \(operation)"])
        }
    }
}
