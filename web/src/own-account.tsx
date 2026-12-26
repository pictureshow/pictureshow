/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// AUTH-30: a viewer's own password and picture, where their server lets them change these.
import { useId, useRef, useState, type FormEvent } from "react";
import { ClientError, encode, tr, type Jellyfin } from "@pictureshow/core";
import { Icon } from "./icons";
import { PersonFace, pictureChanged } from "./person";
import { Sheet } from "./sheet";

export type OwnAccount = {
    mayChange: boolean;
    /** Without a password there is none to ask for first. */
    hasPassword: boolean;
    hasPicture: boolean;
};
export const ownAccount = (user: {
    Policy?: { EnableUserPreferenceAccess?: boolean };
    HasPassword?: boolean;
    PrimaryImageTag?: string | null;
}): OwnAccount => ({
    mayChange: user.Policy?.EnableUserPreferenceAccess === true,
    hasPassword: user.HasPassword !== false,
    hasPicture: !!user.PrimaryImageTag,
});

export function OwnAccountRows({
    client,
    own,
    onOwn,
}: {
    client: Jellyfin;
    own: OwnAccount;
    onOwn: (own: OwnAccount) => void;
}) {
    const [open, setOpen] = useState<"password" | "picture">(),
        [changed, setChanged] = useState(false),
        row = (page: "password" | "picture", label: string) => (
            <button
                className="ps-choice"
                data-focus={"settings:own-" + page}
                onClick={() => {
                    setChanged(false);
                    setOpen(page);
                }}
            >
                {label}
                <Icon name="chevron-right" />
            </button>
        );
    return (
        <>
            {row("password", tr("Change password"))}
            {changed && <p role="status">{tr("Password changed")}</p>}
            {row("picture", tr("Profile picture"))}
            {open === "password" && (
                <Password
                    client={client}
                    asksCurrent={own.hasPassword}
                    close={() => setOpen(undefined)}
                    done={() => {
                        onOwn({ ...own, hasPassword: true });
                        setOpen(undefined);
                        setChanged(true);
                    }}
                />
            )}
            {open === "picture" && (
                <Picture
                    client={client}
                    has={own.hasPicture}
                    onHas={(hasPicture) => onOwn({ ...own, hasPicture })}
                    close={() => setOpen(undefined)}
                />
            )}
        </>
    );
}

export function Password({
    client,
    asksCurrent,
    close,
    done,
}: {
    client: Jellyfin;
    asksCurrent: boolean;
    close: () => void;
    done: () => void;
}) {
    const [problem, setProblem] = useState(""),
        [busy, setBusy] = useState(false),
        form = useRef<HTMLFormElement>(null),
        problemId = useId();
    async function change(e: FormEvent) {
        e.preventDefault();
        if (busy) return;
        const field = (name: string) =>
                form.current!.elements.namedItem(name) as HTMLInputElement,
            again = (name: string, why: string) => {
                field(name).value = "";
                field(name).focus();
                setProblem(why);
            },
            next = field("new").value;
        if (next !== field("again").value)
            return again("again", tr("The new passwords aren't the same."));
        setBusy(true);
        setProblem("");
        try {
            await client.request("Users/Password", {
                CurrentPw: asksCurrent ? field("current").value : "",
                NewPw: next,
            });
            done();
        } catch (e) {
            if (!form.current) return;
            setBusy(false);
            if (e instanceof ClientError && e.status === 403 && asksCurrent)
                again("current", tr("That isn't your current password."));
            else setProblem(e instanceof Error ? e.message : String(e));
        }
    }
    const field = (name: string, label: string, complete: string) => (
        <label>
            {label}
            <input
                name={name}
                type="password"
                required
                autoComplete={complete}
                aria-describedby={problem ? problemId : undefined}
                data-first={
                    name === (asksCurrent ? "current" : "new") || undefined
                }
            />
        </label>
    );
    return (
        <Sheet title={tr("Change password")} close={close}>
            <p>
                {tr(
                    "Every other device signed in as {user} will be signed out. This one stays signed in.",
                    { user: client.account!.user.Name },
                )}
            </p>
            <form ref={form} onSubmit={(e) => void change(e)}>
                {/* The browser's own password store goes by the name in front of them. */}
                <input
                    name="username"
                    autoComplete="username"
                    value={client.account!.user.Name}
                    readOnly
                    hidden
                />
                {/* Not shown: autofill names. */}
                {asksCurrent &&
                    field(
                        "current",
                        tr("Current password"),
                        "current-password",
                    )}
                {field("new", tr("New password"), "new-password")}
                {field("again", tr("New password again"), "new-password")}
                {problem && (
                    <p role="alert" id={problemId}>
                        {problem}
                    </p>
                )}
                <button className="primary" aria-disabled={busy}>
                    {busy ? tr("Saving…") : tr("Change password")}
                </button>
            </form>
        </Sheet>
    );
}

/** The middle of the photo, upright, no larger than a face is ever shown. As text, which is how the server wants it. */
async function square(file: Blob) {
    const photo = await createImageBitmap(file),
        side = Math.min(photo.width, photo.height),
        canvas = document.createElement("canvas");
    canvas.width = canvas.height = 640;
    canvas
        .getContext("2d")!
        .drawImage(
            photo,
            (photo.width - side) / 2,
            (photo.height - side) / 2,
            side,
            side,
            0,
            0,
            640,
            640,
        );
    photo.close();
    // Not shown: image type.
    const type = "image/jpeg";
    return new Blob([canvas.toDataURL(type, 0.88).split(",")[1]], { type });
}
function Picture({
    client,
    has,
    onHas,
    close,
}: {
    client: Jellyfin;
    has: boolean;
    onHas: (has: boolean) => void;
    close: () => void;
}) {
    const [busy, setBusy] = useState(false),
        [problem, setProblem] = useState(""),
        chooser = useRef<HTMLInputElement>(null),
        account = client.account!;
    async function send(file?: File) {
        setBusy(true);
        setProblem("");
        try {
            let picture: Blob | undefined;
            if (file)
                try {
                    picture = await square(file);
                } catch {
                    setProblem(
                        tr("This picture can't be opened. Choose another."),
                    );
                    return;
                }
            await client.request(
                "UserImage?userId=" + encode(account.user.Id),
                picture,
                picture ? "POST" : "DELETE",
            );
            await pictureChanged(account);
            onHas(!!picture);
        } catch (e) {
            setProblem(e instanceof Error ? e.message : String(e));
        } finally {
            setBusy(false);
        }
    }
    return (
        <Sheet title={tr("Profile picture")} close={close}>
            <div className="own-picture" aria-busy={busy}>
                <PersonFace account={account} className="account-face" />
            </div>
            <input
                ref={chooser}
                type="file"
                accept="image/*"
                hidden
                onChange={(e) => {
                    const file = e.target.files?.[0];
                    e.target.value = "";
                    if (file) void send(file);
                }}
            />
            <button
                className="ps-choice"
                data-first
                aria-disabled={busy}
                onClick={() => !busy && chooser.current!.click()}
            >
                {busy ? tr("Saving…") : tr("Choose a picture")}
            </button>
            {has && (
                <button
                    className="ps-choice"
                    aria-disabled={busy}
                    onClick={() => !busy && void send()}
                >
                    {tr("Remove picture")}
                </button>
            )}
            {problem && <p role="alert">{problem}</p>}
        </Sheet>
    );
}
