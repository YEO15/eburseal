/*
 * "Diplômes émis" (task 21): the diplomas of the institution, for its issuers and its administrator.
 *
 * Contract (docs/api-contract.md): GET /api/diplomas?page&size&q&state (list and counts),
 * POST /api/diplomas/{id}/copies (new copy, application/pdf), POST /api/diplomas/{id}/revocation.
 * The server sends only the institution's own diplomas and checks every permission again:
 * the administrator sees the list; only an issuer gets the buttons (copy, withdrawal).
 *
 * Security and privacy rules:
 *  - the holder's name is never stored by EburSeal, so it is never shown here: a diploma is found
 *    by its student number (compared by the server, never kept) or its title, or by its reference
 *    (the first 8 characters of its identifier, as in the issuance report);
 *  - every value from the server is checked (UUID, lengths, numbers) and written with textContent;
 *  - a withdrawal is final: the user types the reference shown to confirm it (no slip of the mouse);
 *  - a new copy is saved straight to the computer and kept nowhere in the page.
 */
import { api, currentUser, el, icon, say } from "./api.js";
import { action, ask, emptyState, table } from "./ui.js";

const SIZE = 20;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const HEX16 = /^[0-9a-f]{16}$/i;
const FILTERS = [["all", "Tous"], ["valid", "Valides"], ["revoked", "Retirés"]];
// POST /api/diplomas/{id}/copies is not served yet: the button stays hidden until it is, so that
// it never answers "introuvable" for a diploma that exists.
const NEW_COPY_READY = false;
const DAY = new Intl.DateTimeFormat("fr-FR", { day: "numeric", month: "short", year: "numeric" });
const SHORT = new Intl.DateTimeFormat("fr-FR", { day: "numeric", month: "short" });

const content = document.getElementById("dip-content");
let notice = null;
let query = { page: 0, q: "", state: "all" };
let typing = null;
let generation = 0;                 // answers of an older search are ignored
let lastCopy = null;                // { reference, copies } of the copy just downloaded

export function showDiplomas(noticeElement) {
    notice = noticeElement;
    say(notice, "");
    query = { page: 0, q: "", state: "all" };
    lastCopy = null;
    content.replaceChildren();
    load();
}

/** Called at logout: nothing of the previous session stays on screen. */
export function resetDiplomas() {
    clearTimeout(typing);
    generation++;
    content.replaceChildren();
}

const canAct = () => currentUser()?.role === "ISSUER";
const reference = (id) => id.slice(0, 8).toLowerCase();

// ------------------------------------------------------------------ loading

async function load() {
    const ticket = ++generation;
    const params = new URLSearchParams({ page: String(query.page), size: String(SIZE) });
    if (query.q !== "") {
        params.set("q", query.q);
    }
    if (query.state !== "all") {
        params.set("state", query.state);
    }
    const answer = await api("/diplomas?" + params);
    if (ticket !== generation) {
        return;
    }
    const data = answer.ok ? read(answer.data) : null;
    if (data === null) {
        if (answer.status !== 401) {
            say(notice, answer.ok ? "Réponse inattendue du service : réessayez plus tard." : answer.message, "error");
        }
        return;
    }
    render(data);
}

function count(value) {
    return Number.isInteger(value) && value >= 0 && value <= 1e9 ? value : null;
}

function day(value) {
    if (value === null || value === undefined) {
        return null;
    }
    const date = typeof value === "string" && value.length <= 40 ? new Date(value) : new Date(NaN);
    return Number.isNaN(date.getTime()) ? undefined : date;
}

/** The answer of GET /diplomas, checked, or null. */
function read(data) {
    if (!data || !Array.isArray(data.items) || data.items.length > 100 || !data.counts) {
        return null;
    }
    const counts = { issued: count(data.counts.issued), valid: count(data.counts.valid), revoked: count(data.counts.revoked) };
    const total = count(data.total);
    const page = count(data.page);
    if (Object.values(counts).includes(null) || total === null || page === null) {
        return null;
    }
    const items = [];
    for (const raw of data.items) {
        const issuedAt = day(raw?.issuedAt);
        const revokedAt = day(raw?.revokedAt);
        const ok = raw && typeof raw.diplomaId === "string" && UUID.test(raw.diplomaId)
            && typeof raw.title === "string" && raw.title.length > 0 && raw.title.length <= 200
            && Number.isInteger(raw.year) && raw.year >= 1950 && raw.year <= 2100
            && issuedAt instanceof Date && revokedAt !== undefined && count(raw.copies) !== null;
        if (!ok) {
            return null;
        }
        items.push({ id: raw.diplomaId.toLowerCase(), title: raw.title, year: raw.year, issuedAt, revokedAt,
            copies: raw.copies });
    }
    return { items, counts, total, page };
}

// ------------------------------------------------------------------ display

/** The search bar stays in place between answers: typing is never interrupted by a reload. */
function frame() {
    if (content.querySelector("#dip-search") !== null) {
        return;
    }
    const search = el("input", { id: "dip-search", type: "search", autocomplete: "off", spellcheck: "false",
        maxlength: "64", placeholder: "Matricule, intitulé ou référence", "aria-label": "Rechercher un diplôme" });
    search.addEventListener("input", () => {
        clearTimeout(typing);
        typing = setTimeout(() => {
            query = { ...query, q: search.value.trim(), page: 0 };
            lastCopy = null;
            load();
        }, 350);
    });
    content.replaceChildren(
        el("div", { className: "summary dip-stats" }),
        el("div", { className: "dip-tools" }, el("div", { className: "search" }, icon("search"), search),
            el("div", { className: "segmented", role: "group", "aria-label": "État des diplômes" })),
        el("p", { className: "dip-hint" }, icon("info-circle"),
            "Les noms des diplômés ne sont jamais conservés : retrouvez un diplôme par le matricule exact, "
            + "l'intitulé ou la référence du rapport d'émission."),
        el("div", { className: "dip-list" }));
}

function render({ items, counts, total, page }) {
    if (counts.issued === 0) {
        const go = canAct() ? el("a", { href: "#/issuer", className: "button-link" }, icon("certificate"),
            "Émettre une promotion") : document.createTextNode("");
        content.replaceChildren(emptyState("file-certificate", "Aucun diplôme émis pour l'instant",
            "Les diplômes de votre établissement apparaîtront ici dès la première promotion émise.", go));
        return;
    }
    frame();
    content.querySelector(".dip-stats").replaceChildren(
        stat(counts.issued, counts.issued > 1 ? "diplômes émis" : "diplôme émis", ""),
        stat(counts.valid, counts.valid > 1 ? "valides" : "valide", "ok"),
        stat(counts.revoked, counts.revoked > 1 ? "retirés" : "retiré", "ko"));
    content.querySelector(".segmented").replaceChildren(...FILTERS.map(([value, label]) => {
        const button = el("button", { type: "button", className: query.state === value ? "on" : "" }, label);
        button.setAttribute("aria-pressed", String(query.state === value));
        button.addEventListener("click", () => {
            query = { ...query, state: value, page: 0 };
            load();
        });
        return button;
    }));

    const parts = [];
    if (lastCopy !== null) {
        parts.push(el("div", { className: "notice ok dip-copy", role: "status" }, icon("download"),
            el("div", {}, el("b", { text: "Nouvelle copie téléchargée" }),
                el("small", { text: "Diplôme " + lastCopy.reference + " : copie n° " + lastCopy.copies
                    + ". Chaque copie est unique et traçable : remettez-la à une seule personne. "
                    + "Les copies précédentes restent valables." }))));
    }
    if (query.q !== "") {
        parts.push(el("p", { className: "dip-found" }, icon("search"),
            total === 0 ? "Aucun diplôme ne correspond à « " + query.q + " »."
                : total + (total > 1 ? " diplômes correspondent" : " diplôme correspond") + " à « " + query.q + " »."));
    }
    if (items.length > 0) {
        const headers = ["Diplôme", "Référence", "Émis le", "Copies", "État"];
        parts.push(table(headers, items.map((item) => ({
            search: "",
            cells: [
                el("div", {}, el("div", { className: "dip-title", text: item.title }),
                    el("div", { className: "dip-sub", text: "Promotion " + item.year })),
                el("span", { className: "dip-ref", text: reference(item.id) }),
                DAY.format(item.issuedAt),
                String(item.copies),
                item.revokedAt === null
                    ? el("span", { className: "pill ok" }, icon("circle-check"), "Valide")
                    : el("span", { className: "pill off" }, icon("ban"),
                        item.revokedAt ? "Retiré le " + SHORT.format(item.revokedAt) : "Retiré")
            ],
            actions: actionsFor(item)
        }))));
        const first = page * SIZE + 1;
        const last = page * SIZE + items.length;
        const previous = action("arrow-left", "Précédents", () => { query = { ...query, page: page - 1 }; load(); });
        const next = action("arrow-right", "Suivants", () => { query = { ...query, page: page + 1 }; load(); });
        previous.hidden = page === 0;
        next.hidden = last >= total;
        parts.push(el("div", { className: "dip-pager" },
            el("span", { text: first + " à " + last + " sur " + total }), el("span", {}, previous, next)));
    } else if (query.q === "") {
        parts.push(el("p", { className: "dip-found", text: query.state === "revoked"
            ? "Aucun diplôme retiré." : "Aucun diplôme valide." }));
    }
    content.querySelector(".dip-list").replaceChildren(...parts);
}

function stat(value, label, kind) {
    return el("div", { className: "stat " + kind }, el("div", { className: "v", text: value.toLocaleString("fr-FR") }),
        el("div", { className: "l", text: label }));
}

function actionsFor(item) {
    if (item.revokedAt !== null) {
        return [el("span", { className: "dip-final", text: "Définitif" })];
    }
    if (!canAct()) {
        return [];
    }
    const revoke = action("ban", "Retirer", () => withdraw(item));
    revoke.classList.add("warn");
    if (!NEW_COPY_READY) {
        return [revoke];
    }
    const copy = action("download", "Nouvelle copie", () => newCopy(item, copy));
    return [copy, revoke];
}

// ------------------------------------------------------------------ actions (issuer only)

async function newCopy(item, button) {
    button.disabled = true;
    say(notice, "");
    const answer = await api("/diplomas/" + item.id + "/copies", { method: "POST", as: "blob", timeout: 90000 });
    button.disabled = false;
    if (!answer.ok || !answer.data) {
        const message = answer.status === 409 ? "Ce diplôme a été retiré : aucune nouvelle copie n'est possible."
            : answer.status === 404 ? "Ce diplôme est introuvable." : answer.message;
        if (answer.status !== 401) {
            say(notice, message, "error");
        }
        if (answer.status === 409 || answer.status === 404) {
            load();
        }
        return;
    }
    const copyId = answer.headers.get("Copy-Id") || "";
    const suffix = HEX16.test(copyId) ? "-" + copyId.toLowerCase() : "";
    save(answer.data, "diplome-" + reference(item.id) + "-copie" + suffix + ".pdf");
    lastCopy = { reference: reference(item.id), copies: item.copies + 1 };
    load();
}

async function withdraw(item) {
    const ref = reference(item.id);
    const confirmed = await ask({
        title: "Retirer ce diplôme ?",
        text: item.title + " · Promotion " + item.year + " (" + item.copies + (item.copies > 1 ? " copies" : " copie")
            + "). Toutes ses copies seront déclarées « retirées » lors des vérifications. "
            + "Le retrait est définitif : il ne pourra pas être annulé.",
        confirm: "Retirer définitivement",
        danger: true,
        field: {
            label: "Pour confirmer, saisissez la référence " + ref,
            check: (value) => (value.toLowerCase() === ref ? "" : "Saisissez exactement la référence " + ref + ".")
        }
    });
    if (confirmed === null) {
        return;
    }
    const answer = await api("/diplomas/" + item.id + "/revocation", { method: "POST" });
    if (answer.ok) {
        lastCopy = null;
        say(notice, "Diplôme " + ref + " retiré. Il sera déclaré « retiré » à chaque vérification.", "ok");
    } else if (answer.status !== 401) {
        say(notice, answer.status === 404 ? "Ce diplôme est introuvable." : answer.message, "error");
    }
    load();
}

function save(blob, name) {
    const url = URL.createObjectURL(blob);
    const link = document.createElement("a");
    link.href = url;
    link.download = name;
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 30000);
}
