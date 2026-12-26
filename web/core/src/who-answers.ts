/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
/**
 * AUTH-25: who answers at a saved address without encryption? In another network another machine can have that address,
 * and it would get the viewer's sign-in with the first request. So before one goes there, the address says which server
 * it is: once per network, for everyone who waits. Over https the certificate has said it already, and this machine's
 * own addresses are the same in every network.
 *
 * An id is public: this protects from a stranger's machine that happens to stand there, not from one that copies the id.
 */
export type Verdict = "go" | "another" | "unreachable";
/** A network that changes again and again under the question is none to send a sign-in over. */
const MOST_CHANGES = 5;
const bare = (id: string) => id.trim().toLowerCase().replaceAll("-", "");
/** The address without its query, comparable; undefined when nobody has to be asked there. */
function plain(address: string) {
    const u = new URL(address);
    return u.protocol !== "http:" ||
        /^(localhost|.*\.localhost|127\..*|\[::1\])$/.test(u.hostname)
        ? undefined
        : u.origin + u.pathname.replace(/\/+$/, "");
}
export class WhoAnswers {
    private seen = new Map<
        string,
        { id: string; network: unknown; at: number }
    >();
    private open = new Map<
        string,
        { network: unknown; answer: Promise<string | undefined> }
    >();
    constructor(
        /** Which network this is, read at each request: anything equal while it is the same one. */
        readonly network: () => unknown,
        /** The id of the server at an address; undefined when none answers or it says no id. */
        private ask: (address: string) => Promise<string | undefined>,
        /** How long an answer counts, in milliseconds: not every change of the network is told. */
        private lasts = Infinity,
        private clock = () => Date.now(),
    ) {}
    /** Connecting has just shown who answers there. `on`: the network as it was before the server was asked. */
    saw(address: string, id: string, on: unknown) {
        const place = plain(address);
        if (place) this.keep(place, bare(id), on);
    }
    /**
     * Whether a sign-in may go to the server it belongs to. At once where the answer is known, so that a last report
     * still leaves with a page that closes. An answer that is only old doesn't hold up what is `playing`: that goes on
     * while the address is asked again.
     */
    check(
        address: string,
        id: string,
        playing = false,
    ): Verdict | Promise<Verdict> {
        const place = plain(address),
            wanted = bare(id);
        // A server that never told its id has nothing to compare.
        if (!place || !wanted) return "go";
        const known = this.seen.get(place);
        if (known?.network !== this.network() || known?.id !== wanted)
            return this.wait(place, wanted);
        if (this.fresh(known)) return "go";
        const again = this.wait(place, wanted);
        return playing ? "go" : again;
    }
    private keep(place: string, id: string, network: unknown) {
        this.seen.set(place, { id, network, at: this.clock() });
    }
    private fresh = (known: { at: number }) =>
        this.clock() - known.at < this.lasts;
    private async wait(place: string, wanted: string): Promise<Verdict> {
        for (let i = 0; i < MOST_CHANGES; i++) {
            const now = this.network(),
                known = this.seen.get(place);
            if (
                known?.network === now &&
                known?.id === wanted &&
                this.fresh(known)
            )
                return "go";
            let question = this.open.get(place);
            if (question?.network !== now) {
                question = { network: now, answer: this.answer(place, now) };
                this.open.set(place, question);
                const mine = question;
                void mine.answer.finally(() => {
                    if (this.open.get(place) === mine) this.open.delete(place);
                });
            }
            const said = await question!.answer;
            // What was asked on the network before says nothing about this one.
            if (this.network() === now)
                return !said
                    ? "unreachable"
                    : said === wanted
                      ? "go"
                      : "another";
        }
        return "unreachable";
    }
    private async answer(place: string, now: unknown) {
        const said = bare((await this.ask(place).catch(() => "")) ?? "");
        if (said && this.network() === now) this.keep(place, said, now);
        return said || undefined;
    }
}
