/*
 * Shared pieces of the workspaces (tasks 19 and 20): confirmation dialog, invitation link,
 * status pills, lists, empty states. Everything is built with el() / textContent: no HTML parsing.
 */
import { el, icon } from "./api.js";

// ------------------------------------------------------------------ dialog

const dialog = document.getElementById("dialog");
const dialogForm = document.getElementById("dialog-form");
const dialogTitle = document.getElementById("dialog-title");
const dialogText = document.getElementById("dialog-text");
const dialogField = document.getElementById("dialog-field");
const dialogLabel = document.getElementById("dialog-label");
const dialogInput = document.getElementById("dialog-input");
const dialogError = document.getElementById("dialog-error");
const dialogOk = document.getElementById("dialog-ok");
const dialogCancel = document.getElementById("dialog-cancel");
let validate = null;

dialogForm.addEventListener("submit", (event) => {
    if (event.submitter && event.submitter.value === "ok" && validate !== null) {
        const error = validate(dialogInput.value.trim());
        if (error) {
            event.preventDefault();
            showFieldError(dialogInput, dialogError, error);
            dialogInput.focus();
        }
    }
});
dialogInput.addEventListener("input", () => showFieldError(dialogInput, dialogError, ""));

/**
 * Asks for a confirmation, or for one value. Resolves to true / the value, or null if cancelled
 * (button, Escape key). The native modal keeps the focus inside and gives it back on close.
 *
 * @param {object} o { title, text, confirm, cancel, danger, field: { label, check(value) -> error or "" } }
 */
export function ask({ title, text, confirm, cancel = "Annuler", danger = false, field = null }) {
    dialogTitle.textContent = title;
    dialogText.textContent = text;
    dialogOk.replaceChildren(document.createTextNode(confirm));
    dialogOk.className = danger ? "danger" : "primary";
    dialogCancel.textContent = cancel;
    dialogField.hidden = field === null;
    dialogInput.value = "";
    showFieldError(dialogInput, dialogError, "");
    validate = field === null ? null : field.check;
    if (field !== null) {
        dialogLabel.textContent = field.label;
    }
    dialog.returnValue = "";
    return new Promise((resolve) => {
        dialog.addEventListener("close", () => {
            if (dialog.returnValue !== "ok") {
                resolve(null);
            } else {
                resolve(field === null ? true : dialogInput.value.trim());
            }
            dialogInput.value = "";
        }, { once: true });
        dialog.showModal();
        (field === null ? dialogOk : dialogInput).focus();
    });
}

/** Marks a field as invalid (or valid again with an empty message). */
export function showFieldError(input, target, message) {
    target.textContent = message;
    target.hidden = message === "";
    if (message === "") {
        input.removeAttribute("aria-invalid");
    } else {
        input.setAttribute("aria-invalid", "true");
    }
}

// ------------------------------------------------------------------ invitation link

const DATE = new Intl.DateTimeFormat("fr-FR", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });

export function formatDate(iso) {
    const date = new Date(iso);
    return Number.isNaN(date.getTime()) ? "" : DATE.format(date);
}

/** The address of the activation page for a token (in the fragment: never sent to a server). */
export function activationLink(token) {
    return location.origin + location.pathname + "#/activation?token=" + encodeURIComponent(token);
}

/**
 * Shows an invitation link ONCE in the given container: the server keeps only its fingerprint
 * and cannot give it again. Cleared by clearLink() (closing, logout, another view).
 */
export function showLink(container, { login, token, expiresAt }) {
    const field = el("input", { type: "text", readonly: "", "aria-label": "Lien d'invitation", spellcheck: "false" });
    field.value = activationLink(token);
    const copy = el("button", { type: "button", className: "small" }, icon("copy"), "Copier");
    copy.addEventListener("click", async () => {
        try {
            await navigator.clipboard.writeText(field.value);
        } catch {
            field.select();                      // no clipboard access: the user copies it himself
            return;
        }
        copy.replaceChildren(icon("check"), "Copié");
        copy.classList.add("copied");
        setTimeout(() => {
            copy.replaceChildren(icon("copy"), "Copier");
            copy.classList.remove("copied");
        }, 2000);
    });
    field.addEventListener("focus", () => field.select());
    const close = el("button", { type: "button", className: "ghost close" }, "J'ai transmis le lien");
    close.addEventListener("click", () => clearLink(container));
    container.replaceChildren(el("div", { className: "link-box", role: "region", "aria-label": "Lien d'invitation" },
        el("h3", {}, icon("link"), "Lien d'invitation pour " + login),
        el("div", { className: "link-row" }, field, copy),
        el("p", {}, icon("clock"), "Valable jusqu'au " + formatDate(expiresAt)
            + ", une seule fois. Transmettez-le à la personne concernée : il ne sera plus affiché."),
        close));
    copy.focus();
}

export function clearLink(container) {
    container.replaceChildren();
}

// ------------------------------------------------------------------ lists

const PILLS = {
    ACTIVE: ["ok", "circle-check", "Actif"],
    SUSPENDED: ["off", "player-pause", "Suspendu"],
    DISABLED: ["off", "ban", "Désactivé"],
    PENDING: ["wait", "hourglass", "Invitation en attente"],
    SOON: ["soon", "clock", "Expire bientôt"],
    EXPIRED: ["exp", "clock", "Expirée"]
};

const DAY = new Intl.DateTimeFormat("fr-FR", { day: "numeric", month: "short" });

/**
 * Where an invitation stands, from the server's own count (secondsLeft): the page does not
 * depend on the clock of the user's computer. Returns { status, detail, expired }.
 */
export function invitationState(invitation) {
    const left = Math.max(0, Math.floor(Number(invitation.secondsLeft) || 0));
    if (invitation.expired === true || left === 0) {
        const date = new Date(invitation.expiresAt);
        return { status: "EXPIRED", expired: true,
            detail: "Jamais utilisée" + (Number.isNaN(date.getTime()) ? "" : " · le " + DAY.format(date)) };
    }
    if (left < 3600) {
        return { status: "SOON", expired: false, detail: "Plus que " + Math.ceil(left / 60) + " min" };
    }
    if (left < 86400) {
        return { status: "SOON", expired: false, detail: "Plus que " + Math.ceil(left / 3600) + " h" };
    }
    const days = Math.floor(left / 86400);
    return { status: "PENDING", expired: false, detail: "Expire dans " + days + (days > 1 ? " jours" : " jour") };
}

/** A warning above a list ("1 invitation a expiré..."), with a button that goes to the first one. */
export function expiredBanner(count, goTo) {
    if (count === 0) {
        return document.createTextNode("");
    }
    const see = el("button", { type: "button", className: "small" }, "Voir");
    see.addEventListener("click", goTo);
    return el("div", { className: "banner", role: "status" }, icon("alert-triangle"),
        el("span", { text: count > 1 ? count + " invitations ont expiré sans être utilisées."
            : "1 invitation a expiré sans être utilisée." }), see);
}

/** A status as a pill: an icon AND a word, never the color alone (accessibility). */
export function pill(status) {
    const [kind, name, label] = PILLS[status] || ["wait", "info-circle", "Inconnu"];
    return el("span", { className: "pill " + kind }, icon(name), label);
}

/** A small action button with its icon. */
export function action(name, label, onClick) {
    const button = el("button", { type: "button", className: "small" }, icon(name), label);
    button.addEventListener("click", onClick);
    return button;
}

/**
 * A list: headers + rows of cells. On a phone each row becomes a card (style.css, data-label).
 * Each row: { cells: [node or text], actions: [button], search: "text to filter on" }.
 */
export function table(headers, rows) {
    const body = el("tbody");
    for (const row of rows) {
        const tr = el("tr");
        tr.dataset.search = row.search.toLocaleLowerCase("fr");
        row.cells.forEach((cell, i) => tr.append(el("td", { "data-label": headers[i] }, cell)));
        tr.append(el("td", { className: "row-actions" }, ...row.actions));
        body.append(tr);
    }
    return el("table", { className: "list" },
        el("thead", {}, el("tr", {}, ...headers.map((h) => el("th", { text: h })), el("th", {},
            el("span", { className: "sr-only", text: "Actions" })))),
        body);
}

/** A search field above a list, shown only when the list is long enough to need it. */
export function searchFor(list, label, minRows = 10) {
    if (list.tBodies[0].rows.length < minRows) {
        return document.createTextNode("");
    }
    const input = el("input", { type: "search", "aria-label": label, placeholder: label, autocomplete: "off" });
    input.addEventListener("input", () => {
        const wanted = input.value.trim().toLocaleLowerCase("fr");
        for (const row of list.tBodies[0].rows) {
            row.hidden = wanted !== "" && !row.dataset.search.includes(wanted);
        }
    });
    return el("div", { className: "search" }, icon("search"), input);
}

/** What an empty list shows instead: an invitation to act, not a blank table. */
export function emptyState(name, title, text, button) {
    return el("div", { className: "empty" },
        el("span", { className: "empty-icon" }, icon(name)),
        el("h3", { text: title }), el("p", { text }), button);
}
