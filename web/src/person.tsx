/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useState } from "react";
import {
    askForPicture,
    networkOptions,
    resolve,
    type Account,
} from "../core/src/index";

type Person = Pick<Account, "server" | "user">;

/** A person's own colour behind their initial: the same one Android gives them, dark enough for white type. */
export function personColor(userId: string) {
    let hash = 0;
    for (let i = 0; i < userId.length; i++)
        hash = (Math.imul(hash, 31) + userId.charCodeAt(i)) | 0;
    return `hsl(${(hash & 0x7fffffff) % 360} 42% 36%)`;
}

/** A picture anybody may see, whole (APP-11); undefined when the server has none. */
export async function publicPicture(url: string, afresh = false) {
    let none = false;
    const picture = await askForPicture(async (again) => {
        const response = await fetch(url, {
            ...networkOptions(url),
            ...((again || afresh) && { cache: "reload" }),
            signal: AbortSignal.timeout(30000),
        });
        none = !response.ok;
        return response;
    });
    return none ? undefined : picture;
}
// One request per person and page: the server answers 404 for someone without a picture, every time.
const pictures = new Map<string, Promise<string | undefined>>();
const changed = new EventTarget();
// The picture is public on the server, so nobody's token goes along (AUTH-20).
const address = (account: Person) =>
    resolve(
        account.server.url,
        `Users/${encodeURIComponent(account.user.Id)}/Images/Primary?fillHeight=320&fillWidth=320&quality=90`,
    );
/** Somebody has another picture now, or none: every face of theirs on this page shows it. */
export async function pictureChanged(account: Person) {
    pictures.delete(address(account));
    await picture(account, true);
    // Not shown: event name.
    changed.dispatchEvent(new Event("change"));
}
function picture(account: Person, afresh = false) {
    const url = address(account);
    let found = pictures.get(url);
    if (!found) {
        found = publicPicture(url, afresh)
            .then((image) =>
                image?.type.startsWith("image/")
                    ? URL.createObjectURL(image)
                    : undefined,
            )
            .catch(() => {
                // Out of reach just now is not the same as having none.
                pictures.delete(url);
                return undefined;
            });
        pictures.set(url, found);
    }
    return found;
}

/** The person's picture in a circle; their initial on their colour until it is there, and for good when there is none. */
export function PersonFace({
    account,
    className,
}: {
    account: Person;
    className: string;
}) {
    const [source, setSource] = useState<{ of: string; url?: string }>(),
        of = account.server.id + ":" + account.user.Id,
        url = source?.of === of ? source.url : undefined;
    useEffect(() => {
        let live = true;
        const read = () =>
            void picture(account).then((url) => {
                if (live) setSource({ of, url });
            });
        read();
        changed.addEventListener("change", read);
        return () => {
            live = false;
            changed.removeEventListener("change", read);
        };
    }, [of, account.server.url]);
    return (
        <span
            className={className + " person-face"}
            style={{ backgroundColor: personColor(account.user.Id) }}
            aria-hidden="true"
        >
            {url ? (
                <img
                    src={url}
                    alt=""
                    onError={() => setSource({ of, url: undefined })}
                />
            ) : (
                account.user.Name.trim().charAt(0).toUpperCase() || "?"
            )}
        </span>
    );
}
