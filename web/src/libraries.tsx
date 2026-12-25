/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { Waiting } from "./waiting";
import { useEffect, useState } from "react";
import { Jellyfin, ClientError, encode, tr } from "@pictureshow/core";

import { useReach } from "./reach";
import { homeNotice } from "../core/src/home";
import {
    CARD_FIELDS,
    accountKey,
    errorText,
    catalog,
    notifyExpired,
    useScrollMemory,
    RetryNotice,
    type CatalogItem,
    type ItemPage,
    type Props,
} from "./catalog-base";
import { Cards } from "./cards";
const libraryCache = new WeakMap<Jellyfin, CatalogItem[]>();
export function Libraries({ client, navigate, onError }: Props) {
    const [items, setItems] = useState<CatalogItem[] | undefined>(() =>
            libraryCache.get(client),
        ),
        [error, setError] = useState(""),
        [attempt, setAttempt] = useState(0);
    const [offline, setOffline] = useState(false),
        [loading, load] = useState(true);
    const { pulling, reach } = useReach(client, offline, loading, false, () =>
        setAttempt((a) => a + 1),
    );
    useEffect(() => {
        let live = true;
        load(true);
        catalog<ItemPage>(
            client,
            `UserViews?includeHidden=true&fields=${encode(CARD_FIELDS)}`,
        )
            .then((page) => {
                if (live) {
                    libraryCache.set(client, page.Items);
                    setItems(page.Items);
                    setOffline(false);
                    setError("");
                }
            })
            .catch((e) => {
                if (live) {
                    const network =
                        e instanceof ClientError && e.kind === "NETWORK";
                    setOffline(network);
                    if (!network) {
                        libraryCache.delete(client);
                        setItems(undefined);
                    }
                    setError(errorText(e));
                    notifyExpired(client, e, onError);
                }
            })
            .finally(() => {
                if (live) load(false);
            });
        return () => {
            live = false;
        };
    }, [client, attempt]);
    const ref = useScrollMemory(`libraries:${accountKey(client)}`, !!items);
    return (
        <div className="catalog-page" ref={ref}>
            <h1 className="libraries-title">{tr("Libraries")}</h1>
            {pulling && (
                <p role="status" className="sr-only">
                    {tr("Refreshing libraries…")}
                </p>
            )}
            {!items && !error && (
                <Waiting shape="wide">{tr("Loading libraries…")}</Waiting>
            )}
            {error && (
                <RetryNotice
                    error={
                        homeNotice(
                            offline,
                            error,
                            !!items?.length,
                            false,
                            client.server.name,
                            reach,
                        ).text ?? ""
                    }
                    retry={() => setAttempt((value) => value + 1)}
                />
            )}
            {items?.length ? (
                <Cards
                    row={{
                        key: "libraries",
                        title: tr("Your libraries"),
                        items,
                    }}
                    grid
                    client={client}
                    navigate={navigate}
                    onError={onError}
                />
            ) : (
                items && (
                    <div className="catalog-empty">
                        <p>{tr("No libraries are available.")}</p>
                        <button
                            onClick={() => setAttempt((value) => value + 1)}
                        >
                            {tr("Refresh")}
                        </button>
                    </div>
                )
            )}
        </div>
    );
}
