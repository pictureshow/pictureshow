// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public enum ServerText {
    private static let named: [String: UInt32] = [
        "amp": 38, "lt": 60, "gt": 62, "quot": 34, "apos": 39,
        "nbsp": 0xA0, "ndash": 0x2013, "mdash": 0x2014, "hellip": 0x2026, "lsquo": 0x2018,
        "rsquo": 0x2019, "ldquo": 0x201C, "rdquo": 0x201D, "laquo": 0xAB, "raquo": 0xBB,
        "copy": 0xA9, "reg": 0xAE, "trade": 0x2122, "deg": 0xB0, "middot": 0xB7,
        "bull": 0x2022, "times": 0xD7, "eacute": 0xE9, "egrave": 0xE8, "ecirc": 0xEA,
        "euml": 0xEB, "aacute": 0xE1, "agrave": 0xE0, "acirc": 0xE2, "auml": 0xE4,
        "aring": 0xE5, "atilde": 0xE3, "ccedil": 0xE7, "iacute": 0xED, "iuml": 0xEF,
        "ntilde": 0xF1, "oacute": 0xF3, "ocirc": 0xF4, "ouml": 0xF6, "otilde": 0xF5,
        "oslash": 0xF8, "uacute": 0xFA, "ugrave": 0xF9, "uuml": 0xFC, "szlig": 0xDF,
        "Eacute": 0xC9, "Aacute": 0xC1, "Ouml": 0xD6, "Uuml": 0xDC, "Auml": 0xC4,
        "Ntilde": 0xD1, "Ccedil": 0xC7, "iexcl": 0xA1, "iquest": 0xBF, "euro": 0x20AC,
        "pound": 0xA3, "yen": 0xA5, "cent": 0xA2, "frac12": 0xBD, "frac14": 0xBC,
        "frac34": 0xBE, "shy": 0xAD,
    ]
    private static let entity = try! NSRegularExpression(pattern: #"&(#[0-9]{1,7}|#[xX][0-9A-Fa-f]{1,6}|[A-Za-z][A-Za-z0-9]{1,31});"#)

    /// Decode once, after removing markup. Encoded angle brackets remain literal.
    public static func clean(_ text: String) -> String {
        guard text.contains("&") || text.contains("<") else { return text }
        let stripped = text.replacingOccurrences(of: #"<\s*(br\s*/?|/\s*p\s*)>"#, with: "\n", options: [.regularExpression, .caseInsensitive])
            .replacingOccurrences(of: #"</?[A-Za-z][^<>]*>"#, with: "", options: .regularExpression)
        let decoded = NSMutableString(string: stripped)
        for match in entity.matches(in: stripped, range: NSRange(location: 0, length: decoded.length)).reversed() {
            let body = decoded.substring(with: match.range(at: 1))
            let code: UInt32?
            if body.lowercased().hasPrefix("#x") { code = UInt32(body.dropFirst(2), radix: 16) }
            else if body.hasPrefix("#") { code = UInt32(body.dropFirst()) }
            else { code = named[body] }
            if let code, code > 0, let scalar = Unicode.Scalar(code) {
                decoded.replaceCharacters(in: match.range, with: String(scalar))
            }
        }
        return (decoded as String).replacingOccurrences(of: #"[ \t]*\n[ \t]*\n(?:[ \t]*\n)+"#, with: "\n\n", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
