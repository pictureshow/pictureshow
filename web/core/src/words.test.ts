/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { afterEach, expect, test } from "vitest";
import {
    Words,
    commas,
    counted,
    decimal,
    listed,
    sentences,
    tr,
    trIn,
    trn,
} from "./index";

type WordsCase = {
    id: string;
    operation: string;
    input: {
        language?: string;
        context?: string;
        text?: string;
        values?: Record<string, string>;
        count?: number;
        one?: string;
        other?: string;
        wanted?: string[];
        spoken?: string[];
    };
    expected: string | null;
};

type WordsSpec = {
    files: Record<string, string>;
    cases: WordsCase[];
};

const specDir =
    process.env.PICTURESHOW_SPEC ??
    fileURLToPath(new URL("../../../spec", import.meta.url));
const spec = JSON.parse(
    readFileSync(resolve(specDir, "words/cases.json"), "utf8"),
) as WordsSpec;

afterEach(() => Words.use(Words.ENGLISH));

function answer(
    operation: string,
    input: WordsCase["input"],
): string | null {
    if (typeof input.language === "string") {
        Words.use(input.language, spec.files[input.language]);
    }
    switch (operation) {
        case "say":
            return typeof input.context === "string"
                ? trIn(input.context, input.text!, input.values)
                : tr(input.text!, input.values);
        case "count":
            return trn(input.count!, input.one!, input.other!);
        case "pick":
            return Words.pick(input.wanted!, input.spoken!);
        default:
            throw new Error(`Unknown operation ${operation}`);
    }
}

test("spec/words/cases.json: every shared case matches", () => {
    const ids = new Set(spec.cases.map((entry) => entry.id));
    expect(ids.size).toBe(spec.cases.length);
    expect(spec.cases.length).toBeGreaterThan(50);

    const ran = new Set<string>();
    const wrong: string[] = [];
    for (const entry of spec.cases) {
        const actual = answer(entry.operation, entry.input);
        ran.add(entry.id);
        if (actual !== entry.expected) {
            wrong.push(
                `${entry.id}: expected ${JSON.stringify(entry.expected)}, got ${JSON.stringify(actual)}`,
            );
        }
    }
    expect(ran.size).toBe(spec.cases.length);
    expect(wrong).toEqual([]);
    expect(() => answer("unknown", {})).toThrow(/Unknown operation/);
});

/** A word at least a third longer than English finds what a long language would cut off. */
test("the test language lengthens every word", () => {
    Words.use(Words.TEST);
    const plain = "Clears out shows you gave up on. TV, HDR and 5.1";
    const said = tr(plain).replace(/^⟦|⟧$/g, "").split(" ");
    const before = plain.split(" ");
    expect(said).toHaveLength(before.length);
    before.forEach((word, index) => {
        const after = said[index];
        expect(
            after.length * 3,
            `${word} became ${after}`,
        ).toBeGreaterThanOrEqual(word.length * 4 - 3);
    });
});

/** Lists and numbers follow the language too, and a count can bring its own way of writing the number. */
test("lists and numbers are written as the language does", () => {
    expect(
        [0, 1, 2, 3].map((n) => listed(["A", "B", "C"].slice(0, n))),
    ).toEqual(["", "A", "A and B", "A, B and C"]);
    expect(
        trn(1_234, "{n} show", "{n} shows", { n: counted(1_234) }),
    ).toBe("1,234 shows");
    Words.use(
        "de",
        'msgid "{some} and {last}"\nmsgstr "{some} und {last}"\n',
    );
    expect(listed(["A", "B", "C"])).toBe("A, B und C");
    expect([
        counted(1_234),
        decimal(7.5, 2),
        decimal(2.0, 2, true),
    ]).toEqual(["1.234", "7,5", "2,00"]);
});

/** A broken rule in a file falls back to counting as English does, and never to nothing. */
test("a broken plural rule counts like English", () => {
    Words.use(
        "xx",
        'msgid ""\nmsgstr "Plural-Forms: nplurals=2; plural=n===;\\n"\n\n' +
            'msgid "{n} show"\nmsgid_plural "{n} shows"\nmsgstr[0] "{n} a"\nmsgstr[1] "{n} b"\n',
    );
    expect([0, 1, 2].map((n) => trn(n, "{n} show", "{n} shows"))).toEqual([
        "0 b",
        "1 a",
        "2 b",
    ]);
});

test("letters outside the basic plane are not cut in half by the test language", () => {
    Words.use(Words.TEST);
    expect(tr("𐐀")).toBe("⟦𐐀𐐨⟧");
    expect(Array.from(tr("𐐀"))).toEqual(["⟦", "𐐀", "𐐨", "⟧"]);
    Words.use(Words.TEST_RIGHT_TO_LEFT);
    expect(tr("𐐀")).toBe("⟦\u202E𐐀𐐨\u202C⟧");
    expect(Words.rightToLeft).toBe(true);
    expect(Words.isTest).toBe(true);
});

test("right-to-left isolates inserted strings only, and given marks platform text in test languages", () => {
    Words.use("ar", spec.files.ar);
    expect(tr("Room {room} for {user}", { room: 4, user: "Ana" })).toBe(
        "Room 4 for \u2068Ana\u2069",
    );
    expect(Words.given("Deutsch")).toBe("Deutsch");

    Words.use(Words.ENGLISH);
    expect(commas(["AC-3", "E-AC-3", "DTS"])).toBe("AC-3, E-AC-3, DTS");
    expect(sentences(["Done.", "Ready."])).toBe("Done. Ready.");

    Words.use(Words.TEST);
    expect(Words.given("Home")).toBe("⟦Hóóómé⟧");
    expect(Words.given("Deutsch")).toBe("⟦Dééééútsch⟧");
});
