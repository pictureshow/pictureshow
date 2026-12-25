/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

export type WordValues = Record<string, unknown>;

const ENGLISH = "en" as const;
const TEST = "en-XA" as const;
const TEST_RIGHT_TO_LEFT = "ar-XB" as const;

const RIGHT_TO_LEFT = new Set([
    "ar",
    "ckb",
    "dv",
    "fa",
    "he",
    "ps",
    "sd",
    "ug",
    "ur",
    "yi",
]);

const HOLE = /\{(\w+)\}/g;
const WORD = /[\p{L}\p{N}'’]+/gu;
const PLAIN = "aeiouyAEIOUY";
const ACCENTED = "áéíóúýÁÉÍÓÚÝ";
const TOKEN = /\d+|n|\|\||&&|[=!<>]=|[-<>+*/%!?:()]/g;

const LEVELS: readonly (readonly string[])[] = [
    ["||"],
    ["&&"],
    ["==", "!="],
    ["<=", ">=", "<", ">"],
    ["+", "-"],
    ["*", "/", "%"],
];

function hasOwn(object: WordValues, key: string): boolean {
    return Object.prototype.hasOwnProperty.call(object, key);
}

function truth(value: boolean): number {
    return value ? 1 : 0;
}

function applyOperator(operator: string, a: number, b: number): number {
    switch (operator) {
        case "==":
            return truth(a === b);
        case "!=":
            return truth(a !== b);
        case "<=":
            return truth(a <= b);
        case ">=":
            return truth(a >= b);
        case "<":
            return truth(a < b);
        case ">":
            return truth(a > b);
        case "+":
            return a + b;
        case "-":
            return a - b;
        case "*":
            return a * b;
        case "/":
            return b === 0 ? 0 : Math.trunc(a / b);
        case "%":
            return b === 0 ? 0 : a % b;
        case "&&":
            return truth(a !== 0 && b !== 0);
        default:
            return truth(a !== 0 || b !== 0);
    }
}

class PluralReader {
    private readonly parts: string[];
    private at = 0;

    constructor(text: string) {
        const found = Array.from(text.matchAll(TOKEN), (match) => match[0]);
        if (found.join("") !== text.replace(/\s+/g, "")) {
            throw new Error("Unexpected token in plural rule");
        }
        this.parts = found;
    }

    whole(): (n: number) => number {
        const expression = this.choice();
        if (this.at !== this.parts.length) {
            throw new Error("Trailing token in plural rule");
        }
        return expression;
    }

    private took(part: string): boolean {
        if (this.parts[this.at] !== part) return false;
        this.at++;
        return true;
    }

    private choice(): (n: number) => number {
        const test = this.joined(0);
        if (!this.took("?")) return test;
        const yes = this.choice();
        if (!this.took(":")) {
            throw new Error("Expected ':' in plural rule");
        }
        const no = this.choice();
        return (n) => (test(n) !== 0 ? yes(n) : no(n));
    }

    private joined(level: number): (n: number) => number {
        if (level === LEVELS.length) return this.single();
        let left = this.joined(level + 1);
        while (true) {
            const operator = LEVELS[level].find((op) => this.took(op));
            if (operator === undefined) return left;
            const before = left;
            const right = this.joined(level + 1);
            left = (n) => applyOperator(operator, before(n), right(n));
        }
    }

    private single(): (n: number) => number {
        if (this.took("!")) {
            const inner = this.single();
            return (n) => truth(inner(n) === 0);
        }
        if (this.took("(")) {
            const inner = this.choice();
            if (!this.took(")")) {
                throw new Error("Expected ')' in plural rule");
            }
            return inner;
        }
        if (this.took("n")) return (n) => n;
        const token = this.parts[this.at++];
        if (token === undefined || !/^\d+$/.test(token)) {
            throw new Error("Expected number in plural rule");
        }
        const number = Number(token);
        if (!Number.isSafeInteger(number)) {
            throw new Error("Number out of range in plural rule");
        }
        return () => number;
    }
}

/**
 * Which form a number takes, in the words of the file's own Plural-Forms header: a C expression over n.
 * Every value is a number, and true is 1.
 */
class PluralRule {
    static readonly english = new PluralRule(2, (n) => (n === 1 ? 0 : 1));

    private constructor(
        private readonly forms: number,
        private readonly expression: (n: number) => number,
    ) {}

    form(count: number): number {
        const value = Math.trunc(Math.abs(count));
        const result = Math.trunc(this.expression(value));
        return Math.max(0, Math.min(this.forms - 1, result));
    }

    static read(header: string): PluralRule | null {
        const match = /nplurals\s*=\s*(\d+)/.exec(header);
        const forms = match ? Number(match[1]) : 0;
        if (!Number.isSafeInteger(forms) || forms <= 0) return null;
        const pluralAt = header.indexOf("plural=");
        if (pluralAt < 0) return null;
        const afterPlural = header.slice(pluralAt + "plural=".length);
        const semi = afterPlural.indexOf(";");
        const text = semi < 0 ? afterPlural : afterPlural.slice(0, semi);
        try {
            return new PluralRule(forms, new PluralReader(text).whole());
        } catch {
            return null;
        }
    }
}

function unquoted(text: string): string {
    const trimmed = text.trim();
    const inner =
        trimmed.length >= 2 &&
        trimmed.startsWith('"') &&
        trimmed.endsWith('"')
            ? trimmed.slice(1, -1)
            : trimmed;
    if (!inner.includes("\\")) return inner;
    let out = "";
    let at = 0;
    while (at < inner.length) {
        const letter = inner[at++];
        if (letter !== "\\" || at === inner.length) {
            out += letter;
        } else {
            const escaped = inner[at++];
            out +=
                escaped === "n"
                    ? "\n"
                    : escaped === "t"
                      ? "\t"
                      : escaped === "r"
                        ? "\r"
                        : escaped;
        }
    }
    return out;
}

function entryKey(context: string | null, text: string): string {
    return context === null ? text : `${context}\u0004${text}`;
}

/** One language's gettext file. Empty entries and ones marked "fuzzy" (a translator should look again) are left out. */
class WordsCatalog {
    private constructor(
        private readonly entries: Map<string, string[]>,
        private readonly rule: PluralRule,
    ) {}

    one(context: string | null, text: string): string | undefined {
        return this.entries.get(entryKey(context, text))?.[0];
    }

    many(one: string, count: number): string | undefined {
        const forms = this.entries.get(entryKey(null, one));
        if (!forms) return undefined;
        return forms[this.rule.form(count)];
    }

    static read(file: string): WordsCatalog {
        const entries = new Map<string, string[]>();
        let rule = PluralRule.english;
        const fields = new Map<string, string>();
        let fuzzy = false;
        let field: string | null = null;

        function keep(): void {
            if (fields.size === 0) return;
            const text = fields.get("msgid");
            if (text !== undefined) {
                const forms: string[] = [];
                for (const [name, value] of fields) {
                    if (name.startsWith("msgstr")) forms.push(value);
                }
                if (text.length === 0 && !fields.has("msgctxt")) {
                    const headerLine = forms[0]
                        ?.split(/\r\n|\r|\n/)
                        .find((line) => line.startsWith("Plural-Forms:"));
                    const parsed = headerLine
                        ? PluralRule.read(headerLine)
                        : null;
                    if (parsed) rule = parsed;
                } else if (
                    !fuzzy &&
                    forms.length > 0 &&
                    forms.every((form) => form.length > 0)
                ) {
                    entries.set(
                        entryKey(fields.get("msgctxt") ?? null, text),
                        forms,
                    );
                }
            }
            fields.clear();
            fuzzy = false;
            field = null;
        }

        for (const raw of file.split(/\r\n|\r|\n/)) {
            const line = raw.trim();
            if (line.length === 0) {
                keep();
                fuzzy = false;
            } else if (line.startsWith("#")) {
                // A comment opens the next entry, also where the blank line between them is missing.
                if (fields.has("msgstr") || fields.has("msgstr[0]")) keep();
                if (line.startsWith("#,") && line.includes("fuzzy")) {
                    fuzzy = true;
                }
            } else if (line.startsWith('"')) {
                if (field !== null) {
                    fields.set(field, (fields.get(field) ?? "") + unquoted(line));
                }
            } else {
                const space = line.indexOf(" ");
                const name = space < 0 ? line : line.slice(0, space);
                const rest = space < 0 ? "" : line.slice(space + 1);
                if (
                    name === "msgctxt" ||
                    (name === "msgid" && fields.has("msgid"))
                ) {
                    keep();
                }
                field = name;
                fields.set(name, unquoted(rest));
            }
        }
        keep();
        return new WordsCatalog(entries, rule);
    }
}

type Spoken = { language: string; catalog: WordsCatalog | null };

let spoken: Spoken = { language: ENGLISH, catalog: null };

function isTestLanguage(language: string): boolean {
    return language === TEST || language === TEST_RIGHT_TO_LEFT;
}

function readsRightToLeft(language: string): boolean {
    const dash = language.indexOf("-");
    const base = (dash < 0 ? language : language.slice(0, dash)).toLowerCase();
    return RIGHT_TO_LEFT.has(base);
}

function canonical(tag: string): string {
    const parts = tag.replace(/_/g, "-").split("-").filter(Boolean);
    const first = (parts[0] ?? "").toLowerCase();
    const language =
        first === "no"
            ? "nb"
            : first === "iw"
              ? "he"
              : first === "in"
                ? "id"
                : first;
    const rest = parts.slice(1).map((part) => part.toLowerCase());
    if (
        language === "zh" &&
        !rest.includes("hans") &&
        !rest.includes("hant")
    ) {
        const script =
            rest.includes("tw") || rest.includes("hk") || rest.includes("mo")
                ? "hant"
                : "hans";
        return ["zh", script, ...rest].join("-");
    }
    return [language, ...rest].join("-");
}

function pick(
    wanted: Iterable<string>,
    available: Iterable<string>,
): string | null {
    const choices = [...available];
    const normalized = choices.map(canonical);
    for (const tag of wanted) {
        const asked = canonical(tag);
        if (!asked) continue;
        for (let step = asked; step; ) {
            const index = normalized.indexOf(step);
            if (index >= 0) return choices[index];
            const cut = step.lastIndexOf("-");
            step = cut < 0 ? "" : step.slice(0, cut);
        }
        // Another script is another written language: Traditional never stands in for Simplified.
        if (!asked.startsWith("zh")) {
            const askedBase = asked.split("-")[0];
            const neighbour = choices.find(
                (candidate) =>
                    !isTestLanguage(candidate) &&
                    candidate.split("-")[0].toLowerCase() === askedBase,
            );
            if (neighbour !== undefined) return neighbour;
        }
    }
    return null;
}

function longer(text: string): string {
    // Iterate by code point so letters outside the basic plane are never cut in half.
    const letters = Array.from(text);
    const extra = Math.floor((letters.length + 2) / 3);
    let grows = letters.findIndex((letter) => PLAIN.includes(letter));
    if (grows < 0) grows = letters.length - 1;
    return letters
        .map((letter, index) => {
            const plain = PLAIN.indexOf(letter);
            const shown = plain < 0 ? letter : ACCENTED[plain];
            return index === grows
                ? shown + shown.toLowerCase().repeat(extra)
                : shown;
        })
        .join("");
}

/** At least a third longer in every word, accented, and in brackets: ⟦Laaánguuáágee⟧. */
function lengthened(text: string, backwards: boolean): string {
    const stretch = (segment: string) =>
        segment.replace(WORD, (match) => {
            const stretched = longer(match);
            // Android's own right-to-left test language turns each word around the same way.
            return backwards ? `\u202E${stretched}\u202C` : stretched;
        });
    let at = 0;
    let out = "⟦";
    for (const match of text.matchAll(HOLE)) {
        const start = match.index ?? 0;
        out += stretch(text.slice(at, start));
        out += match[0];
        at = start + match[0].length;
    }
    out += stretch(text.slice(at));
    return out + "⟧";
}

/** A translation asking for a name the sentence doesn't have would show its braces; English is better. */
function fits(text: string, values?: WordValues): boolean {
    for (const match of text.matchAll(HOLE)) {
        if (!values || !hasOwn(values, match[1])) return false;
    }
    return true;
}

function fill(now: Spoken, text: string, values?: WordValues): string {
    const sentence = isTestLanguage(now.language)
        ? lengthened(text, now.language === TEST_RIGHT_TO_LEFT)
        : text;
    if (!values) return sentence;
    const isolate = readsRightToLeft(now.language);
    return sentence.replace(HOLE, (match, name: string) => {
        if (!hasOwn(values, name)) return match;
        const value = values[name];
        // A name written the other way must not reorder the sentence around it.
        return isolate && typeof value === "string"
            ? `\u2068${value}\u2069`
            : String(value);
    });
}

function say(
    context: string | null,
    text: string,
    values?: WordValues,
): string {
    const now = spoken;
    const translated = now.catalog?.one(context, text);
    const chosen =
        translated !== undefined && fits(translated, values)
            ? translated
            : text;
    return fill(now, chosen, values);
}

function countWord(
    count: number,
    one: string,
    other: string,
    values: WordValues,
): string {
    const now = spoken;
    const translated = now.catalog?.many(one, count);
    const chosen =
        translated !== undefined && fits(translated, values)
            ? translated
            : count === 1
              ? one
              : other;
    return fill(now, chosen, values);
}

function deviceLocale(): string | undefined {
    try {
        return Intl.DateTimeFormat().resolvedOptions().locale;
    } catch {
        return undefined;
    }
}

function primaryLanguage(tag: string): string {
    const base = tag.split(/[-_]/)[0]?.toLowerCase() ?? "";
    try {
        return new Intl.Locale(base).language;
    } catch {
        return base;
    }
}

function numberFormat(
    locale: string,
    options: Intl.NumberFormatOptions,
): Intl.NumberFormat {
    try {
        return new Intl.NumberFormat(locale, options);
    } catch {
        return new Intl.NumberFormat(ENGLISH, options);
    }
}

/**
 * What Pictureshow says, in the viewer's language (spec/words/README.md). The English sentence is the key, so a sentence
 * nobody has translated yet shows in English. Text is looked up when it is shown: never keep the answer in a constant.
 */
export function tr(text: string, values?: WordValues): string {
    return say(null, text, values);
}

/** `tr` for a word with more than one job; `context` says which this is, for the translator only. */
export function trIn(
    context: string,
    text: string,
    values?: WordValues,
): string {
    return say(context, text, values);
}

/**
 * A sentence that changes with a number. `{n}` is `count`; the language decides how many forms there are. Pass
 * `{ n: counted(count) }` where the number can pass a thousand.
 */
export function trn(
    count: number,
    one: string,
    other: string,
    values?: WordValues,
): string {
    const merged =
        values && hasOwn(values, "n") && values.n !== undefined
            ? values
            : values
              ? { ...values, n: count }
              : { n: count };
    return countWord(count, one, other, merged);
}

/** Names in one phrase: "German", "German and French", "German, French and Spanish". */
export function listed(items: readonly string[]): string {
    if (items.length < 2) return items[0] ?? "";
    const before = commas(items.slice(0, -1));
    const last = items[items.length - 1];
    const word = last.toLowerCase();
    if (
        (word.startsWith("i") || word.startsWith("hi")) &&
        !word.startsWith("hie")
    ) {
        return trIn("before an i sound", "{some} and {last}", {
            some: before,
            last,
        });
    }
    return tr("{some} and {last}", { some: before, last });
}

/** Names after each other with no "and": "AC-3, E-AC-3, DTS". */
export function commas(items: readonly string[]): string {
    if (items.length === 0) return "";
    return items.reduce((some, next) =>
        trIn("in a list", "{some}, {next}", { some, next }),
    );
}

/** Whole sentences after each other, with the space the language puts between them (Chinese has none). */
export function sentences(items: readonly string[]): string {
    if (items.length === 0) return "";
    return items.reduce((first, next) =>
        tr("{first} {next}", { first, next }),
    );
}

/** A number the way the app's language writes it: 1,234 or 1.234. */
export function counted(number: number): string {
    return numberFormat(Words.locale, {
        maximumFractionDigits: 0,
    }).format(number);
}

/** A number with at most `places` places after the point, or always that many when `fixed`: 7.5 or 7,5. */
export function decimal(
    number: number,
    places: number,
    fixed = false,
): string {
    const digits = Math.max(0, Math.min(20, Math.trunc(places)));
    return numberFormat(Words.locale, {
        maximumFractionDigits: digits,
        minimumFractionDigits: fixed ? digits : 0,
    }).format(number);
}

export const Words = {
    ENGLISH,
    TEST,
    TEST_RIGHT_TO_LEFT,

    get language(): string {
        return spoken.language;
    },

    get isTest(): boolean {
        return isTestLanguage(spoken.language);
    },

    get rightToLeft(): boolean {
        return readsRightToLeft(spoken.language);
    },

    /** For dates, numbers and language names: the device's region where it speaks the app's language, else the app's language alone. */
    get locale(): string {
        const target = isTestLanguage(spoken.language)
            ? ENGLISH
            : spoken.language;
        const device = deviceLocale();
        if (device && primaryLanguage(device) === primaryLanguage(target)) {
            return device;
        }
        return target;
    },

    /** Speaks `language` from now on, out of the text of its file. */
    use(language: string, file?: string | null): void {
        spoken = {
            language,
            catalog: file != null ? WordsCatalog.read(file) : null,
        };
    },

    readsRightToLeft,

    /** The first of `wanted` the app speaks, by region, then script, then language, then a neighbour's; null for none. */
    pick,

    /** A word the platform translated itself (a language's name, a date), marked in a test language like any other. */
    given(text: string): string {
        return isTestLanguage(spoken.language)
            ? lengthened(text, spoken.language === TEST_RIGHT_TO_LEFT)
            : text;
    },
};
