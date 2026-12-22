/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

export type ProfileLock = {
    hash: string;
    askOnStart?: boolean;
    failures?: number;
    failedAt?: number;
};

export const PROFILE_PIN_MIN = 4;
export const PROFILE_PIN_MAX = 8;
export const PROFILE_PIN_FREE_TRIES = 4;
export const PROFILE_PIN_HARD_LIMIT = 10;
export const PROFILE_PIN_RELOCK_AFTER_MS = 5 * 60_000;

export function validProfilePin(pin: string): boolean {
    return (
        pin.length >= PROFILE_PIN_MIN &&
        pin.length <= PROFILE_PIN_MAX &&
        /^[0-9]+$/.test(pin)
    );
}

export type ProfileUnlockReason = "START" | "SWITCH";

export function profilePinNeeded(
    lock: ProfileLock | null | undefined,
    reason: ProfileUnlockReason,
    unlocked: boolean,
): boolean {
    if (!lock) return false;
    if (reason === "SWITCH") return true;
    return (lock.askOnStart ?? true) && !unlocked;
}

export function profilePinWait(failures: number): number {
    if (failures <= PROFILE_PIN_FREE_TRIES) return 0;
    if (failures === 5) return 30_000;
    if (failures === 6) return 60_000;
    if (failures === 7) return 300_000;
    if (failures === 8) return 900_000;
    return 3_600_000;
}

export function profilePinLockedOut(lock: ProfileLock): boolean {
    return (lock.failures ?? 0) >= PROFILE_PIN_HARD_LIMIT;
}

export function profilePinCooldown(lock: ProfileLock, now: number): number {
    if (profilePinLockedOut(lock)) return Number.MAX_SAFE_INTEGER;
    const failures = lock.failures ?? 0;
    const wait = profilePinWait(failures);
    if (wait === 0) return 0;
    const failedAt = lock.failedAt ?? 0;
    const served = now >= failedAt ? now - failedAt : Math.max(0, now);
    return Math.max(0, Math.min(wait, wait - served));
}

export function profilePinAttempt(
    lock: ProfileLock,
    now: number,
    correct: boolean,
): Required<ProfileLock> {
    const normalized: Required<ProfileLock> = {
        hash: lock.hash,
        askOnStart: lock.askOnStart ?? true,
        failures: lock.failures ?? 0,
        failedAt: lock.failedAt ?? 0,
    };
    if (profilePinCooldown(normalized, now) > 0) return normalized;
    if (correct) return { ...normalized, failures: 0, failedAt: 0 };
    return {
        ...normalized,
        failures: normalized.failures + 1,
        failedAt: now,
    };
}

export function profilePinRelock(
    backgroundedAt: number | null | undefined,
    now: number,
): boolean {
    if (backgroundedAt == null) return false;
    if (now < backgroundedAt) return true;
    return now - backgroundedAt >= PROFILE_PIN_RELOCK_AFTER_MS;
}

export function profilePinChangeAllowed(
    lock: ProfileLock | null | undefined,
    pinConfirmed: boolean,
    passwordProven: boolean,
): boolean {
    return lock == null || pinConfirmed || passwordProven;
}

export type ProfilePinProofEvent =
    | "CHANGE_MADE"
    | "VIEWER_CHANGED"
    | "RELOCKED"
    | "SETTINGS_LEFT"
    | "SIGN_IN_LANDED"
    | "SETUP_CANCELLED";

export function profilePinProofKept(event: ProfilePinProofEvent): boolean {
    return event === "SIGN_IN_LANDED" || event === "SETUP_CANCELLED";
}

export function profilePinAwayRuns(
    sceneVisible: boolean,
    pictureInPicture: boolean,
    playing: boolean,
): boolean {
    return !sceneVisible && !(pictureInPicture && playing);
}
