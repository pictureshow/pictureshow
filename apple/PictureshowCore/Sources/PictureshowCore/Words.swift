// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// What Pictureshow says, in the viewer's language (spec/words/README.md). The English sentence is the key, so a
/// sentence nobody has translated yet shows in English. Text is looked up when it is shown, never kept in a constant.
public func tr(_ text: String, _ values: KeyValuePairs<String, Any> = [:]) -> String {
    Words.say(nil, text, values.map { ($0.key, $0.value) })
}

/// `tr` for a word with more than one job; `context` says which this is, for the translator only.
public func trIn(_ context: String, _ text: String, _ values: KeyValuePairs<String, Any> = [:]) -> String {
    Words.say(context, text, values.map { ($0.key, $0.value) })
}

/// A sentence that changes with a number. `{n}` is `count` unless the caller gives its own `n`.
public func trn(_ count: Int, _ one: String, _ other: String, _ values: KeyValuePairs<String, Any> = [:]) -> String {
    Words.count(count, one, other, values.map { ($0.key, $0.value) } + [("n", count)])
}

/// Names in one phrase: "German", "German and French", "German, French and Spanish".
public func listed(_ items: [String]) -> String {
    guard items.count >= 2 else { return items.first ?? "" }
    let before = commas(Array(items.dropLast()))
    let last = items[items.count - 1]
    let lower = last.lowercased()
    if (lower.hasPrefix("i") || lower.hasPrefix("hi")) && !lower.hasPrefix("hie") {
        // For translators: the same phrase where {last} begins with an "i" sound: "francés e inglés". Most languages repeat the other one.
        return trIn("before an i sound", "{some} and {last}", ["some": before, "last": last])
    }
    // For translators: the last two of a list: "German, French and Spanish". {some} may already hold several.
    return tr("{some} and {last}", ["some": before, "last": last])
}

/// Names after each other with no "and": "AC-3, E-AC-3, DTS".
public func commas(_ items: [String]) -> String {
    guard let first = items.first else { return "" }
    return items.dropFirst().reduce(first) { some, next in
        trIn("in a list", "{some}, {next}", ["some": some, "next": next])
    }
}

/// Whole sentences after each other, with the space the language puts between them (Chinese has none).
public func sentences(_ items: [String]) -> String {
    guard let first = items.first else { return "" }
    return items.dropFirst().reduce(first) { first, next in
        // For translators: one sentence after another; each ends with its own full stop.
        tr("{first} {next}", ["first": first, "next": next])
    }
}

/// A number the way the app's language writes it: 1,234 or 1.234.
public func counted(_ number: Int64) -> String {
    let formatter = NumberFormatter()
    formatter.locale = Words.locale
    formatter.numberStyle = .decimal
    formatter.maximumFractionDigits = 0
    return formatter.string(from: NSNumber(value: number)) ?? String(number)
}

public func counted(_ number: Int) -> String {
    counted(Int64(number))
}

/// A number with at most `places` places after the point, or always that many when `fixed`: 7.5 or 7,5.
public func decimal(_ number: Double, places: Int, fixed: Bool = false) -> String {
    let formatter = NumberFormatter()
    formatter.locale = Words.locale
    formatter.numberStyle = .decimal
    formatter.maximumFractionDigits = places
    formatter.minimumFractionDigits = fixed ? places : 0
    formatter.roundingMode = .halfUp
    return formatter.string(from: NSNumber(value: number)) ?? String(number)
}

public enum Words {
    public static let english = "en"

    /// Made-up languages that mark and lengthen everything translated, so what was missed shows at once.
    public static let test = "en-XA"
    public static let testRightToLeft = "ar-XB"

    private final class Spoken: @unchecked Sendable {
        let language: String
        let catalog: WordsCatalog?

        init(language: String, catalog: WordsCatalog?) {
            self.language = language
            self.catalog = catalog
        }
    }

    private final class State: @unchecked Sendable {
        private let lock = NSLock()
        private var current = Spoken(language: Words.english, catalog: nil)

        var spoken: Spoken {
            get { lock.withLock { current } }
            set { lock.withLock { current = newValue } }
        }
    }

    private static let state = State()
    private static let rtlLanguages: Set<String> = ["ar", "ckb", "dv", "fa", "he", "ps", "sd", "ug", "ur", "yi"]
    private static let plainToAccented: [Character: Character] = [
        "a": "á", "e": "é", "i": "í", "o": "ó", "u": "ú", "y": "ý",
        "A": "Á", "E": "É", "I": "Í", "O": "Ó", "U": "Ú", "Y": "Ý"
    ]

    public static var language: String { state.spoken.language }
    public static var isTest: Bool { Self.isTest(language) }
    public static var rightToLeft: Bool { readsRightToLeft(language) }

    /// For dates, numbers and language names: the device's region where it speaks the app's language, else the app's language alone.
    public static var locale: Locale {
        let now = state.spoken
        let spoken = Locale(identifier: isTest(now.language) ? english : now.language)
        let current = Locale.current
        if !current.identifier.lowercased().contains("posix"),
           let code = spoken.language.languageCode,
           current.language.languageCode == code {
            return current
        }
        return spoken
    }

    /// Speaks `language` from now on, out of the text of its file.
    public static func use(_ language: String, file: String? = nil) {
        let catalog = file.map(WordsCatalog.read)
        state.spoken = Spoken(language: language, catalog: catalog)
    }

    public static func isTest(_ language: String) -> Bool {
        language == test || language == testRightToLeft
    }

    public static func readsRightToLeft(_ language: String) -> Bool {
        rtlLanguages.contains(baseLanguage(language))
    }

    /// The first of `wanted` the app speaks, by region, then script, then language, then a neighbour's; nil for none.
    public static func pick(_ wanted: [String], from spoken: [String]) -> String? {
        for tag in wanted {
            if let match = pickOne(tag, from: spoken) { return match }
        }
        return nil
    }

    /// A word the platform translated itself (a language's name, a date), marked in a test language like any other.
    public static func given(_ text: String) -> String {
        let current = state.spoken.language
        return isTest(current) ? lengthened(text, backwards: current == testRightToLeft) : text
    }

    internal static func say(_ context: String?, _ text: String, _ values: [(String, Any)]) -> String {
        let now = state.spoken
        let chosen: String
        if let translated = now.catalog?.one(context: context, text: text), fits(translated, values) {
            chosen = translated
        } else {
            chosen = text
        }
        return fill(now, chosen, values)
    }

    internal static func count(_ count: Int, _ one: String, _ other: String, _ values: [(String, Any)]) -> String {
        let now = state.spoken
        let chosen: String
        if let translated = now.catalog?.many(one: one, count: count), fits(translated, values) {
            chosen = translated
        } else {
            chosen = count == 1 ? one : other
        }
        return fill(now, chosen, values)
    }

    private static func pickOne(_ tag: String, from spoken: [String]) -> String? {
        let asked = canonical(tag)
        guard !asked.isEmpty else { return nil }
        var step = asked
        while true {
            if let match = spoken.first(where: { canonical($0) == step }) { return match }
            guard let dash = step.lastIndex(of: "-") else { break }
            step = String(step[..<dash])
        }
        // Another script is another written language: Traditional never stands in for Simplified.
        guard !asked.hasPrefix("zh") else { return nil }
        let askedBase = baseLanguage(asked)
        return spoken.first { !isTest($0) && baseLanguage(canonical($0)) == askedBase }
    }

    private static func baseLanguage(_ tag: String) -> String {
        let normalized = tag.replacingOccurrences(of: "_", with: "-")
        if let dash = normalized.firstIndex(of: "-") {
            return normalized[..<dash].lowercased()
        }
        return normalized.lowercased()
    }

    private static func canonical(_ tag: String) -> String {
        let parts = tag.replacingOccurrences(of: "_", with: "-").split(separator: "-", omittingEmptySubsequences: true)
        guard let first = parts.first else { return "" }
        let language: String
        switch first.lowercased() {
        case "no": language = "nb"
        case "iw": language = "he"
        case "in": language = "id"
        default: language = first.lowercased()
        }
        let rest = parts.dropFirst().map { $0.lowercased() }
        if language == "zh" && !rest.contains("hans") && !rest.contains("hant") {
            let script = rest.contains(where: { $0 == "tw" || $0 == "hk" || $0 == "mo" }) ? "hant" : "hans"
            return (["zh", script] + rest).joined(separator: "-")
        }
        return ([language] + rest).joined(separator: "-")
    }

    /// A translation asking for a name the sentence doesn't have would show its braces; English is better.
    private static func fits(_ text: String, _ values: [(String, Any)]) -> Bool {
        findHoles(in: text).allSatisfy { hole in values.contains(where: { $0.0 == hole.name }) }
    }

    private static func fill(_ now: Spoken, _ text: String, _ values: [(String, Any)]) -> String {
        let sentence = isTest(now.language) ? lengthened(text, backwards: now.language == testRightToLeft) : text
        guard !values.isEmpty else { return sentence }
        let holes = findHoles(in: sentence)
        guard !holes.isEmpty else { return sentence }
        let isolate = readsRightToLeft(now.language)
        var out = ""
        var cursor = sentence.startIndex
        for hole in holes {
            out += sentence[cursor..<hole.range.lowerBound]
            if let found = values.first(where: { $0.0 == hole.name }) {
                // A name written the other way must not reorder the sentence around it.
                if let string = found.1 as? String {
                    out += isolate ? "\u{2068}\(string)\u{2069}" : string
                } else {
                    out += String(describing: found.1)
                }
            } else {
                out += sentence[hole.range]
            }
            cursor = hole.range.upperBound
        }
        out += sentence[cursor...]
        return out
    }

    private static func findHoles(in text: String) -> [(range: Range<String.Index>, name: String)] {
        var result: [(Range<String.Index>, String)] = []
        var i = text.startIndex
        while i < text.endIndex {
            if text[i] == "{" {
                let nameStart = text.index(after: i)
                var j = nameStart
                while j < text.endIndex && isHoleCharacter(text[j]) {
                    j = text.index(after: j)
                }
                if j > nameStart, j < text.endIndex, text[j] == "}" {
                    let end = text.index(after: j)
                    result.append((i..<end, String(text[nameStart..<j])))
                    i = end
                    continue
                }
            }
            i = text.index(after: i)
        }
        return result
    }

    private static func isHoleCharacter(_ character: Character) -> Bool {
        character == "_" || character.isLetter || character.isNumber
    }

    private static func isWordCharacter(_ character: Character) -> Bool {
        character.isLetter || character.isNumber || character == "'" || character == "\u{2019}"
    }

    /// At least a third longer in every word, accented, and in brackets: ⟦Laaánguuáágee⟧.
    private static func lengthened(_ text: String, backwards: Bool) -> String {
        let holes = findHoles(in: text)
        var out = "⟦"
        var cursor = text.startIndex
        for hole in holes {
            out += lengthenWords(in: text[cursor..<hole.range.lowerBound], backwards: backwards)
            out += text[hole.range]
            cursor = hole.range.upperBound
        }
        out += lengthenWords(in: text[cursor..<text.endIndex], backwards: backwards)
        out += "⟧"
        return out
    }

    private static func lengthenWords(in segment: Substring, backwards: Bool) -> String {
        var out = ""
        var i = segment.startIndex
        while i < segment.endIndex {
            if isWordCharacter(segment[i]) {
                let start = i
                while i < segment.endIndex && isWordCharacter(segment[i]) {
                    i = segment.index(after: i)
                }
                let grown = longer(segment[start..<i])
                // Android's own right-to-left test language turns each word around the same way.
                out += backwards ? "\u{202E}\(grown)\u{202C}" : grown
            } else {
                out.append(segment[i])
                i = segment.index(after: i)
            }
        }
        return out
    }

    private static func longer(_ word: Substring) -> String {
        let letters = Array(word)
        guard !letters.isEmpty else { return String(word) }
        let extra = (letters.count + 2) / 3
        let grows = letters.firstIndex(where: { plainToAccented[$0] != nil }) ?? (letters.count - 1)
        var out = ""
        for (index, letter) in letters.enumerated() {
            let shown = plainToAccented[letter] ?? letter
            out.append(shown)
            if index == grows {
                out += String(repeating: String(shown).lowercased(), count: extra)
            }
        }
        return out
    }
}

/// One language's gettext file. Empty entries and ones marked "fuzzy" (a translator should look again) are left out.
private final class WordsCatalog: Sendable {
    private let entries: [String: [String]]
    private let rule: PluralRule

    private init(entries: [String: [String]], rule: PluralRule) {
        self.entries = entries
        self.rule = rule
    }

    func one(context: String?, text: String) -> String? {
        entries[Self.key(context: context, text: text)]?.first
    }

    func many(one: String, count: Int) -> String? {
        guard let forms = entries[Self.key(context: nil, text: one)] else { return nil }
        let index = rule.form(for: count)
        return index >= 0 && index < forms.count ? forms[index] : nil
    }

    private static func key(context: String?, text: String) -> String {
        guard let context else { return text }
        return "\(context)\u{0004}\(text)"
    }

    static func read(_ file: String) -> WordsCatalog {
        var entries: [String: [String]] = [:]
        var rule = PluralRule.english
        // Kept in file order so msgstr[0], msgstr[1], ... stay aligned with their plural indices.
        var fields: [(name: String, value: String)] = []
        var activeIndex: Int?
        var fuzzy = false

        func hasField(_ name: String) -> Bool {
            fields.contains(where: { $0.name == name })
        }

        func fieldValue(_ name: String) -> String? {
            fields.first(where: { $0.name == name })?.value
        }

        func setField(_ name: String, _ value: String) {
            if let existing = fields.firstIndex(where: { $0.name == name }) {
                fields[existing].value = value
                activeIndex = existing
            } else {
                fields.append((name, value))
                activeIndex = fields.count - 1
            }
        }

        func keep() {
            guard !fields.isEmpty else { return }
            if let text = fieldValue("msgid") {
                let forms = fields.filter { $0.name.hasPrefix("msgstr") }.map(\.value)
                if text.isEmpty && fieldValue("msgctxt") == nil {
                    if let header = forms.first,
                       let pluralLine = lines(of: header).first(where: { $0.hasPrefix("Plural-Forms:") }),
                       let parsed = PluralRule.read(pluralLine) {
                        rule = parsed
                    }
                } else if !fuzzy && !forms.isEmpty && forms.allSatisfy({ !$0.isEmpty }) {
                    entries[key(context: fieldValue("msgctxt"), text: text)] = forms
                }
            }
            fields.removeAll(keepingCapacity: true)
            fuzzy = false
            activeIndex = nil
        }

        let body = file.unicodeScalars.first == "\u{FEFF}"
            ? String(String.UnicodeScalarView(file.unicodeScalars.dropFirst()))
            : file
        for rawLine in lines(of: body) {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            if line.isEmpty {
                keep()
                fuzzy = false
            } else if line.hasPrefix("#") {
                // A comment opens the next entry, also where the blank line between them is missing.
                if hasField("msgstr") || hasField("msgstr[0]") { keep() }
                if line.hasPrefix("#,") && line.contains("fuzzy") { fuzzy = true }
            } else if line.hasPrefix("\"") {
                if let index = activeIndex {
                    fields[index].value += unquoted(line)
                }
            } else {
                let name: String
                let rest: String
                if let space = line.firstIndex(of: " ") {
                    name = String(line[..<space])
                    rest = String(line[line.index(after: space)...])
                } else {
                    name = line
                    rest = line
                }
                if name == "msgctxt" || (name == "msgid" && hasField("msgid")) { keep() }
                setField(name, unquoted(rest))
            }
        }
        keep()
        return WordsCatalog(entries: entries, rule: rule)
    }

    /// Splits on CRLF, LF or CR using Unicode scalars, because Swift treats `\r\n` as one Character.
    private static func lines(of text: String) -> [String] {
        var result: [String] = []
        let scalars = text.unicodeScalars
        var start = scalars.startIndex
        var i = start
        while i < scalars.endIndex {
            let scalar = scalars[i]
            if scalar == "\r" || scalar == "\n" {
                result.append(String(String.UnicodeScalarView(scalars[start..<i])))
                i = scalars.index(after: i)
                if scalar == "\r", i < scalars.endIndex, scalars[i] == "\n" {
                    i = scalars.index(after: i)
                }
                start = i
            } else {
                i = scalars.index(after: i)
            }
        }
        result.append(String(String.UnicodeScalarView(scalars[start..<scalars.endIndex])))
        return result
    }

    private static func unquoted(_ text: String) -> String {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let inner: Substring
        if trimmed.count >= 2, trimmed.hasPrefix("\""), trimmed.hasSuffix("\"") {
            inner = trimmed.dropFirst().dropLast()
        } else {
            inner = trimmed[...]
        }
        guard inner.unicodeScalars.contains("\\") else { return String(inner) }
        var out = String.UnicodeScalarView()
        let scalars = inner.unicodeScalars
        var i = scalars.startIndex
        while i < scalars.endIndex {
            let scalar = scalars[i]
            i = scalars.index(after: i)
            if scalar != "\\" || i == scalars.endIndex {
                out.append(scalar)
            } else {
                let escaped = scalars[i]
                i = scalars.index(after: i)
                switch escaped {
                case "n": out.append("\n")
                case "t": out.append("\t")
                case "r": out.append("\r")
                default: out.append(escaped)
                }
            }
        }
        return String(out)
    }
}

/// Which form a number takes, in the words of the file's own Plural-Forms header: a C expression over n. Every value
/// is a number, and true is 1.
private final class PluralRule: Sendable {
    private struct RuleError: Error {}

    private let forms: Int
    private let expression: @Sendable (Int) -> Int

    private init(forms: Int, expression: @escaping @Sendable (Int) -> Int) {
        self.forms = forms
        self.expression = expression
    }

    func form(for count: Int) -> Int {
        let magnitude = count < 0 ? (count == Int.min ? Int.max : -count) : count
        return min(max(expression(magnitude), 0), forms - 1)
    }

    static let english = PluralRule(forms: 2) { $0 == 1 ? 0 : 1 }

    static func read(_ header: String) -> PluralRule? {
        guard let forms = parseNPlurals(in: header),
              let pluralRange = header.range(of: "plural=") else {
            return nil
        }
        let afterPlural = header[pluralRange.upperBound...]
        let text = afterPlural.firstIndex(of: ";").map { String(afterPlural[..<$0]) } ?? String(afterPlural)
        do {
            var reader = try Reader(text)
            return PluralRule(forms: forms, expression: try reader.whole())
        } catch {
            return nil
        }
    }

    private static let levels: [[String]] = [
        ["||"],
        ["&&"],
        ["==", "!="],
        ["<=", ">=", "<", ">"],
        ["+", "-"],
        ["*", "/", "%"]
    ]

    private static func combine(
        _ op: String,
        _ left: @escaping @Sendable (Int) -> Int,
        _ right: @escaping @Sendable (Int) -> Int
    ) -> @Sendable (Int) -> Int {
        switch op {
        case "||": return { n in (left(n) != 0 || right(n) != 0) ? 1 : 0 }
        case "&&": return { n in (left(n) != 0 && right(n) != 0) ? 1 : 0 }
        case "==": return { n in left(n) == right(n) ? 1 : 0 }
        case "!=": return { n in left(n) != right(n) ? 1 : 0 }
        case "<=": return { n in left(n) <= right(n) ? 1 : 0 }
        case ">=": return { n in left(n) >= right(n) ? 1 : 0 }
        case "<":  return { n in left(n) < right(n) ? 1 : 0 }
        case ">":  return { n in left(n) > right(n) ? 1 : 0 }
        case "+":  return { n in left(n) &+ right(n) }
        case "-":  return { n in left(n) &- right(n) }
        case "*":  return { n in left(n) &* right(n) }
        case "/":  return { n in
            let divisor = right(n)
            if divisor == 0 { return 0 }
            let dividend = left(n)
            return dividend == Int.min && divisor == -1 ? Int.min : dividend / divisor
        }
        default:   return { n in
            let divisor = right(n)
            if divisor == 0 { return 0 }
            let dividend = left(n)
            return dividend == Int.min && divisor == -1 ? 0 : dividend % divisor
        }
        }
    }

    private static func parseNPlurals(in header: String) -> Int? {
        let scalars = header.unicodeScalars
        let keyword = "nplurals".unicodeScalars
        var i = scalars.startIndex
        while i < scalars.endIndex {
            if let afterKeyword = matchPrefix(keyword, in: scalars, at: i) {
                var j = afterKeyword
                while j < scalars.endIndex && scalars[j].properties.isWhitespace { j = scalars.index(after: j) }
                if j < scalars.endIndex && scalars[j] == "=" {
                    j = scalars.index(after: j)
                    while j < scalars.endIndex && scalars[j].properties.isWhitespace { j = scalars.index(after: j) }
                    let digitsStart = j
                    while j < scalars.endIndex && scalars[j] >= "0" && scalars[j] <= "9" { j = scalars.index(after: j) }
                    if j > digitsStart,
                       let value = Int(String(String.UnicodeScalarView(scalars[digitsStart..<j]))),
                       value > 0 {
                        return value
                    }
                }
            }
            i = scalars.index(after: i)
        }
        return nil
    }

    private static func matchPrefix(
        _ prefix: String.UnicodeScalarView,
        in scalars: String.UnicodeScalarView,
        at index: String.Index
    ) -> String.Index? {
        var i = index
        var p = prefix.startIndex
        while p < prefix.endIndex {
            guard i < scalars.endIndex, scalars[i] == prefix[p] else { return nil }
            i = scalars.index(after: i)
            p = prefix.index(after: p)
        }
        return i
    }

    private static func tokenize(_ text: String) throws -> [String] {
        var tokens: [String] = []
        let scalars = text.unicodeScalars
        var i = scalars.startIndex
        while i < scalars.endIndex {
            let s = scalars[i]
            if s.properties.isWhitespace {
                i = scalars.index(after: i)
                continue
            }
            let next = scalars.index(after: i)
            if next < scalars.endIndex {
                let n = scalars[next]
                if (s == "|" && n == "|") || (s == "&" && n == "&") ||
                    ((s == "=" || s == "!" || s == "<" || s == ">") && n == "=") {
                    let afterTwo = scalars.index(after: next)
                    tokens.append(String(String.UnicodeScalarView(scalars[i..<afterTwo])))
                    i = afterTwo
                    continue
                }
            }
            if s == "n" {
                tokens.append("n")
                i = next
            } else if s >= "0" && s <= "9" {
                var end = next
                while end < scalars.endIndex && scalars[end] >= "0" && scalars[end] <= "9" {
                    end = scalars.index(after: end)
                }
                tokens.append(String(String.UnicodeScalarView(scalars[i..<end])))
                i = end
            } else if s == "-" || s == "<" || s == ">" || s == "+" || s == "*" || s == "/" || s == "%" ||
                        s == "!" || s == "?" || s == ":" || s == "(" || s == ")" {
                tokens.append(String(s))
                i = next
            } else {
                throw RuleError()
            }
        }
        return tokens
    }

    private struct Reader {
        private let parts: [String]
        private var at = 0

        init(_ text: String) throws {
            parts = try PluralRule.tokenize(text)
        }

        mutating func whole() throws -> @Sendable (Int) -> Int {
            let expression = try choice()
            guard at == parts.count else { throw RuleError() }
            return expression
        }

        private mutating func took(_ part: String) -> Bool {
            guard at < parts.count, parts[at] == part else { return false }
            at += 1
            return true
        }

        private mutating func choice() throws -> @Sendable (Int) -> Int {
            let test = try joined(0)
            guard took("?") else { return test }
            let yes = try choice()
            guard took(":") else { throw RuleError() }
            let no = try choice()
            return { n in test(n) != 0 ? yes(n) : no(n) }
        }

        private mutating func joined(_ level: Int) throws -> @Sendable (Int) -> Int {
            if level == PluralRule.levels.count { return try single() }
            var left = try joined(level + 1)
            while true {
                var matched: String?
                for candidate in PluralRule.levels[level] {
                    if took(candidate) {
                        matched = candidate
                        break
                    }
                }
                guard let op = matched else { return left }
                let before = left
                let right = try joined(level + 1)
                left = PluralRule.combine(op, before, right)
            }
        }

        private mutating func single() throws -> @Sendable (Int) -> Int {
            if took("!") {
                let inner = try single()
                return { n in inner(n) == 0 ? 1 : 0 }
            }
            if took("(") {
                let inner = try choice()
                guard took(")") else { throw RuleError() }
                return inner
            }
            if took("n") {
                return { $0 }
            }
            guard at < parts.count, let number = Int(parts[at]) else { throw RuleError() }
            at += 1
            return { _ in number }
        }
    }
}
