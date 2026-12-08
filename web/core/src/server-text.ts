/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
const named: Record<string, string> = {
    nbsp: " ",
    ndash: "–",
    mdash: "—",
    hellip: "…",
    lsquo: "‘",
    rsquo: "’",
    ldquo: "“",
    rdquo: "”",
    laquo: "«",
    raquo: "»",
    copy: "©",
    reg: "®",
    trade: "™",
    deg: "°",
    middot: "·",
    bull: "•",
    times: "×",
    eacute: "é",
    egrave: "è",
    ecirc: "ê",
    euml: "ë",
    aacute: "á",
    agrave: "à",
    acirc: "â",
    auml: "ä",
    aring: "å",
    atilde: "ã",
    ccedil: "ç",
    iacute: "í",
    iuml: "ï",
    ntilde: "ñ",
    oacute: "ó",
    ocirc: "ô",
    ouml: "ö",
    otilde: "õ",
    oslash: "ø",
    uacute: "ú",
    ugrave: "ù",
    uuml: "ü",
    szlig: "ß",
    Eacute: "É",
    Aacute: "Á",
    Ouml: "Ö",
    Uuml: "Ü",
    Auml: "Ä",
    Ntilde: "Ñ",
    Ccedil: "Ç",
    iexcl: "¡",
    iquest: "¿",
    euro: "€",
    pound: "£",
    yen: "¥",
    cent: "¢",
    frac12: "½",
    frac14: "¼",
    frac34: "¾",
    shy: "­",
    amp: "&",
    lt: "<",
    gt: ">",
    quot: '"',
    apos: "'",
};
export function serverText(text: string): string {
    if (!/[<&]/.test(text)) return text;
    return text
        .replace(/<\s*(br\s*\/?|\/\s*p\s*)>/gi, "\n")
        .replace(/<\/?[A-Za-z][^<>]*>/g, "")
        .replace(
            /&(#[0-9]{1,7}|#[xX][0-9A-Fa-f]{1,6}|[A-Za-z][A-Za-z0-9]{1,31});/g,
            (match, body: string) => {
                if (!body.startsWith("#")) return named[body] ?? match;
                const code =
                    body[1]?.toLowerCase() === "x"
                        ? parseInt(body.slice(2), 16)
                        : Number(body.slice(1));
                return code > 0 &&
                    code <= 0x10ffff &&
                    !(code >= 0xd800 && code <= 0xdfff)
                    ? String.fromCodePoint(code)
                    : match;
            },
        )
        .replace(/[ \t]*\n[ \t]*\n(?:[ \t]*\n)+/g, "\n\n")
        .trim();
}
// Touch viewer-facing fields at the catalog boundary. Identifiers, secrets, paths and URLs keep their exact wire form.
export function decodeCatalog<T>(value: T): T {
    if (Array.isArray(value)) return value.map(decodeCatalog) as T;
    if (!value || typeof value !== "object") return value;
    const result: Record<string, unknown> = {
        ...(value as Record<string, unknown>),
    };
    for (const key of [
        "Name",
        "Overview",
        "SeriesName",
        "Role",
        "BaselineItemName",
    ])
        if (typeof result[key] === "string")
            result[key] = serverText(result[key] as string);
    for (const key of ["Genres", "Taglines", "ProductionLocations"])
        if (Array.isArray(result[key]))
            result[key] = (result[key] as unknown[]).map((v) =>
                typeof v === "string" ? serverText(v) : v,
            );
    for (const key of [
        "Items",
        "People",
        "Chapters",
        "RemoteTrailers",
        "Studios",
    ])
        if (Array.isArray(result[key]))
            result[key] = decodeCatalog(result[key]);
    return result as T;
}
