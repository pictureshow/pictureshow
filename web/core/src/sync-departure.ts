/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */

const MIN_I64 = -9223372036854775808n;

export type SyncDepartureCause =
    | "MANUAL_LEAVE"
    | "PLAYBACK_STOPPED"
    | "PLAYBACK_ENDED"
    | "PLAYBACK_CLOSED"
    | "EXTERNAL_ROUTE"
    | "MEMBERSHIP_LOST";

export type SyncDeparture = {
    id: bigint;
    groupName: string | null;
    cause: SyncDepartureCause;
};

export type SyncDepartureState = {
    scope: bigint;
    revision: bigint;
    pending: SyncDeparture | null;
    presentedIn: bigint | null;
};

export type SyncDepartureEvent =
    | { kind: "ScopeChanged"; scope: bigint }
    | { kind: "MembershipStarted"; scope: bigint }
    | {
          kind: "Recorded";
          scope: bigint;
          name: string | null;
          cause: SyncDepartureCause;
      }
    | { kind: "Presented"; scope: bigint; id: bigint; chooserSession: bigint }
    | { kind: "Dismissed"; scope: bigint; id: bigint; chooserSession: bigint };

export function reduceSyncDeparture(
    state: SyncDepartureState,
    event: SyncDepartureEvent,
): SyncDepartureState {
    switch (event.kind) {
        case "ScopeChanged":
            return event.scope === state.scope
                ? state
                : {
                      ...state,
                      scope: event.scope,
                      pending: null,
                      presentedIn: null,
                  };
        case "MembershipStarted":
            return event.scope !== state.scope
                ? state
                : { ...state, pending: null, presentedIn: null };
        case "Recorded": {
            if (event.scope !== state.scope) return state;
            const revision = state.revision + 1n;
            const groupName =
                event.name && event.name.trim().length > 0 ? event.name : null;
            return {
                ...state,
                revision,
                pending: { id: revision, groupName, cause: event.cause },
                presentedIn: null,
            };
        }
        case "Presented":
            if (
                event.scope !== state.scope ||
                event.id !== state.pending?.id ||
                event.chooserSession < (state.presentedIn ?? MIN_I64)
            ) {
                return state;
            }
            return { ...state, presentedIn: event.chooserSession };
        case "Dismissed":
            if (
                event.scope !== state.scope ||
                event.id !== state.pending?.id ||
                event.chooserSession !== state.presentedIn
            ) {
                return state;
            }
            return { ...state, pending: null, presentedIn: null };
    }
}
