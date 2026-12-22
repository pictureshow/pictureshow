/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

export function normalizeQuickConnectCode(input: string): string {
    return input.replace(/\s+/g, "").toUpperCase();
}

export function validQuickConnectCode(input: string): boolean {
    const code = normalizeQuickConnectCode(input);
    return code.length === 6 && /^[A-Z0-9]{6}$/.test(code);
}

export type QuickConnectApprovalResult =
    | "APPROVED"
    | "INVALID_INPUT"
    | "WRONG_OR_EXPIRED"
    | "DISABLED"
    | "OFFLINE"
    | "SIGN_IN_REQUIRED"
    | "FAILED";

export function quickConnectApprovalResult(
    status: number,
    approved: boolean | null | undefined,
): QuickConnectApprovalResult {
    if (status >= 200 && status <= 299 && approved === true) return "APPROVED";
    if (
        (status >= 200 && status <= 299 && approved === false) ||
        status === 400 ||
        status === 404 ||
        status === 410
    ) {
        return "WRONG_OR_EXPIRED";
    }
    if (status === 401) return "SIGN_IN_REQUIRED";
    return "FAILED";
}
