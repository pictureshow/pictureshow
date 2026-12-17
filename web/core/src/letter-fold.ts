/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// Latin letters with marks file under their base letter ("Éclair" under E).
export const letterFold: Record<string, string> = {};
for (const [base, marked] of Object.entries({
    A: "ÀÁÂÃÄÅĀĂĄ",
    C: "ÇĆĈĊČ",
    D: "ĎĐ",
    E: "ÈÉÊËĒĔĖĘĚ",
    G: "ĜĞĠĢ",
    H: "ĤĦ",
    I: "ÌÍÎÏĨĪĬĮİ",
    J: "Ĵ",
    K: "Ķ",
    L: "ĹĻĽĿŁ",
    N: "ÑŃŅŇ",
    O: "ÒÓÔÕÖØŌŎŐ",
    R: "ŔŖŘ",
    S: "ŚŜŞŠ",
    T: "ŢŤŦ",
    U: "ÙÚÛÜŨŪŬŮŰŲ",
    W: "Ŵ",
    Y: "ÝŸŶ",
    Z: "ŹŻŽ",
}))
    for (const c of marked) letterFold[c] = base;
