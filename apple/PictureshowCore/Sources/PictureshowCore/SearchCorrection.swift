// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

extension CatalogRules {
    static let titleLetterGroups = ["A":"ÀÁÂÃÄÅĀĂĄ", "C":"ÇĆĈĊČ", "D":"ĎĐ", "E":"ÈÉÊËĒĔĖĘĚ", "G":"ĜĞĠĢ", "H":"ĤĦ", "I":"ÌÍÎÏĨĪĬĮİ", "J":"Ĵ", "K":"Ķ", "L":"ĹĻĽĿŁ", "N":"ÑŃŅŇ", "O":"ÒÓÔÕÖØŌŎŐ", "R":"ŔŖŘ", "S":"ŚŜŞŠ", "T":"ŢŤŦ", "U":"ÙÚÛÜŨŪŬŮŰŲ", "W":"Ŵ", "Y":"ÝŸŶ", "Z":"ŹŻŽ"]

    private static let foldedTitleLetters: [UInt16: UInt16] = {
        var result: [UInt16: UInt16] = [:]
        for (base, variants) in titleLetterGroups {
            for letter in variants.utf16 { result[letter] = base.lowercased().utf16.first! }
        }
        return result
    }()

    private struct TitleWord {
        let start: Int
        let end: Int
        let letters: [UInt16]
    }

    private static func titleWords(_ text: [UInt16]) -> [TitleWord] {
        var words: [TitleWord] = []
        var letters: [UInt16] = []
        var start = 0
        for (index, code) in text.enumerated() {
            if let scalar = UnicodeScalar(code) {
                let properties = scalar.properties
                switch properties.generalCategory {
                case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter, .decimalNumber:
                    if letters.isEmpty { start = index }
                    if code < 128 {
                        letters.append((65...90).contains(code) ? code + 32 : code)
                    } else {
                        let upper = uppercaseUnit(code)
                        letters.append(foldedTitleLetters[upper] ?? properties.lowercaseMapping.utf16.first!)
                    }
                    continue
                default: break
                }
            }
            // Apostrophes stay inside the title span but don't count as a letter.
            if code != 0x27 && code != 0x2019 && !letters.isEmpty {
                words.append(TitleWord(start: start, end: index, letters: letters))
                letters = []
            }
        }
        if !letters.isEmpty { words.append(TitleWord(start: start, end: text.count, letters: letters)) }
        return words
    }

    // The reference compares single UTF-16 units. Full-string case folding expands letters such as ß.
    private static func uppercaseUnit(_ unit: UInt16) -> UInt16 {
        guard let scalar = UnicodeScalar(unit) else { return unit }
        let upper = scalar.properties.uppercaseMapping.utf16
        if upper.count == 1 { return upper.first! }
        let title = scalar.properties.titlecaseMapping.utf16
        return title.count == 1 ? title.first! : unit
    }

    private static func equalIgnoringCase(_ lhs: String, _ rhs: String) -> Bool {
        guard lhs.utf16.count == rhs.utf16.count else { return false }
        return zip(lhs.utf16, rhs.utf16).allSatisfy { left, right in
            if left == right { return true }
            let a = uppercaseUnit(left), b = uppercaseUnit(right)
            if a == b { return true }
            guard let first = UnicodeScalar(a), let second = UnicodeScalar(b) else { return false }
            return first.properties.lowercaseMapping.utf16.first == second.properties.lowercaseMapping.utf16.first
        }
    }

    public static func normalizedSearch(_ query: String) -> String {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return String(decoding: trimmed.utf16.prefix(200), as: UTF16.self).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func slips(_ length: Int) -> Int { length < 4 ? 0 : length < 8 ? 1 : 2 }

    private static func distance(_ a: [UInt16], _ b: [UInt16], limit: Int) -> Int? {
        if limit == 0 { return a == b ? 0 : nil }
        guard abs(a.count - b.count) <= limit else { return nil }
        var previous = Array(0...b.count)
        var beforePrevious = previous
        for (i, letter) in a.enumerated() {
            var row = [i + 1]
            for (j, other) in b.enumerated() {
                var cost = min(previous[j + 1] + 1, row[j] + 1, previous[j] + (letter == other ? 0 : 1))
                if i > 0 && j > 0 && letter == b[j - 1] && a[i - 1] == other {
                    cost = min(cost, beforePrevious[j - 1] + 1)
                }
                row.append(cost)
            }
            beforePrevious = previous
            previous = row
        }
        return previous[b.count] <= limit ? previous[b.count] : nil
    }

    private struct Correction {
        let text: String
        let rank: (slips: Int, spareWords: Int, titleLength: Int)
    }

    private static func correction(words: [TitleWord], title: String) -> Correction? {
        let text = Array(title.utf16)
        let parts = titleWords(text)
        guard !parts.isEmpty else { return nil }
        var first = parts.count - 1, last = 0, total = 0
        for (index, word) in words.enumerated() {
            let length = word.letters.count
            let limit = slips(length)
            var best: (index: Int, cost: Int)?
            for (slot, part) in parts.enumerated() {
                var cost = distance(word.letters, part.letters, limit: limit)
                if index == words.count - 1 && length >= 4 && part.letters.count > length {
                    for end in (length - 1)...(length + 1) {
                        if let prefix = distance(word.letters, Array(part.letters.prefix(end)), limit: limit) {
                            cost = min(cost ?? prefix, prefix)
                        }
                    }
                }
                if let cost, cost < (best?.cost ?? Int.max) { best = (slot, cost) }
                if best?.cost == 0 { break }
            }
            guard let best else {
                // A misplaced gap can still spell the complete title.
                let joined = words.flatMap(\.letters)
                guard let cost = distance(joined, parts.flatMap(\.letters), limit: slips(joined.count)) else { return nil }
                return Correction(text: String(decoding: text[parts[0].start..<parts[parts.count - 1].end], as: UTF16.self),
                                  rank: (cost, 0, text.count))
            }
            first = min(first, best.index)
            last = max(last, best.index)
            total += best.cost
        }
        return Correction(text: String(decoding: text[parts[first].start..<parts[last].end], as: UTF16.self),
                          rank: (total, parts.count - (last - first + 1), text.count))
    }

    public static func correctedSearch(query: String, titles: [String]) -> String? {
        let words = titleWords(Array(query.utf16))
        guard words.reduce(0, { $0 + $1.letters.count }) >= 4 else { return nil }
        var best: Correction?
        for title in titles {
            if let candidate = correction(words: words, title: title), best == nil || candidate.rank < best!.rank {
                best = candidate
            }
        }
        guard let text = best?.text, !equalIgnoringCase(text, normalizedSearch(query)) else { return nil }
        return text
    }
}
