/*
 * Task 19: institutions, for the platform administrator (API: /platform/institutions, task 15).
 * The checks below only help the user: the server applies the same rules, and more.
 */
import { api, el, icon, say, withIcon } from "./api.js";
import { action, ask, clearLink, emptyState, expiredBanner, invitationState, pill, searchFor, showLink, table }
    from "./ui.js";

const ID = /^[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])$/;
const NAME = /^[\p{L}\p{M}\p{N}][\p{L}\p{M}\p{N} .,'’&()/-]{0,118}[\p{L}\p{M}\p{N}.)]$/u;
const LOGIN = /^[A-Za-z0-9._@-]{3,64}$/;

const count = document.getElementById("inst-count");
const content = document.getElementById("inst-content");
const linkSlot = document.getElementById("inst-link");
const addButton = withIcon(document.getElementById("inst-add"), "plus");
const form = document.getElementById("inst-form");
const nameField = document.getElementById("inst-name");
const idField = document.getElementById("inst-id");
const adminField = document.getElementById("inst-admin");
const formMessage = document.getElementById("inst-form-message");
const createButton = document.getElementById("inst-create");
const cancelButton = document.getElementById("inst-cancel");
let notice = null;
let idEdited = false;

/** Called by staff.js each time the view is shown. */
const DAY = new Intl.DateTimeFormat("fr-FR", { day: "numeric", month: "long", year: "numeric", timeZone: "UTC" });

export function showInstitutions(noticeElement) {
    notice = noticeElement;
    load();
}

/** Called at logout: nothing of the previous session stays on screen. */
export function resetInstitutions() {
    closeForm();
    clearLink(linkSlot);
    content.replaceChildren();
    count.textContent = "";
}

async function load() {
    const answer = await api("/platform/institutions");
    if (!answer.ok || !answer.data || !Array.isArray(answer.data.institutions)) {
        if (answer.status !== 401) {
            say(notice, answer.message, "error");
        }
        return;
    }
    render(answer.data.institutions);
}

function render(institutions) {
    const n = institutions.length;
    count.textContent = n === 0 ? "" : n + (n > 1 ? " établissements membres" : " établissement membre");
    if (n === 0) {
        const first = el("button", { type: "button", className: "primary" }, "Ajouter un établissement");
        first.addEventListener("click", openForm);
        content.replaceChildren(emptyState("building", "Ajoutez le premier établissement",
            "Il recevra son propre cachet numérique et son responsable un lien pour activer son compte.",
            withIcon(first, "plus")));
        return;
    }
    const list = table(["Établissement", "Identifiant", "État"], institutions.map((i) => ({
        cells: [String(i.name), el("span", { className: "muted", text: String(i.institutionId) }), stateOf(i)],
        actions: actionsFor(i),
        search: i.name + " " + i.institutionId
    })));
    list.classList.add("institutions");
    const expired = institutions.flatMap(pendingOf).filter((p) => invitationState(p).expired).length;
    content.replaceChildren(
        expiredBanner(expired, () => list.querySelector(".pending.expired button")?.focus()),
        searchFor(list, "Rechercher un établissement"), list);
}

function pendingOf(institution) {
    return Array.isArray(institution.pendingAdmins) ? institution.pendingAdmins : [];
}

/**
 * The institution's state, then each administrator link not used yet: who, until when, and a
 * compact button to withdraw it (next to the invitation it concerns, not among the row's actions).
 */
function stateOf(institution) {
    const name = String(institution.name);
    const id = String(institution.institutionId);
    return el("div", { className: "state" }, pill(institution.status), sealOf(institution),
        ...pendingOf(institution).map((p) => {
            const login = String(p.login);
            const state = invitationState(p);
            const renew = linkButton(state.expired ? "Renvoyer" : "Nouveau lien",
                (state.expired ? "Renvoyer" : "Nouveau lien pour") + " l'invitation de " + login,
                () => renewInvitation(id, name, login, state.expired));
            const withdraw = linkButton("Retirer", "Retirer l'invitation de " + login,
                () => cancelInvitation(id, name, login, state.expired));
            // A suspended institution gets no new link (the server refuses it too).
            const actions = institution.status === "ACTIVE" ? [renew, withdraw] : [withdraw];
            return el("div", { className: "pending " + state.status.toLowerCase() },
                el("div", { className: "pending-who" }, icon(state.expired ? "clock" : "hourglass"),
                    el("span", { text: (state.expired ? "Expirée : " : "En attente : ") + login })),
                el("div", { className: "pending-until", text: state.detail }),
                el("div", { className: "pending-actions" }, ...actions));
        }));
}

/**
 * The institution's digital seal (its signing key): since when, or missing. Without it nothing
 * can be issued: the platform administrator creates it here (an institution added by the account
 * import has none; one added here gets it at once).
 */
function sealOf(institution) {
    const kid = typeof institution.kid === "string" ? institution.kid : "";
    const since = /-(\d{4})(\d{2})(\d{2})(?:-\d{1,3})?$/.exec(kid);
    if (kid !== "") {
        const date = since ? new Date(Date.UTC(+since[1], +since[2] - 1, +since[3])) : null;
        return el("div", { className: "seal-state" }, icon("key"),
            el("span", { text: date && !Number.isNaN(date.getTime())
                ? "Cachet numérique depuis le " + DAY.format(date) : "Cachet numérique actif" }));
    }
    if (institution.status !== "ACTIVE") {
        return el("div", { className: "seal-state" }, icon("key"), el("span", { text: "Aucun cachet numérique" }));
    }
    const name = String(institution.name);
    const id = String(institution.institutionId);
    return el("div", { className: "seal-state missing" }, icon("alert-triangle"),
        el("span", { text: "Aucun cachet numérique : émission impossible" }),
        linkButton("Créer le cachet", "Créer le cachet numérique de " + name, () => rotateKey(id, name, false)));
}

function linkButton(text, label, onClick) {
    const button = el("button", { type: "button", className: "link-button", "aria-label": label }, text);
    button.addEventListener("click", onClick);
    return button;
}

function actionsFor(institution) {
    const name = String(institution.name);
    const id = String(institution.institutionId);
    if (institution.status === "ACTIVE") {
        const actions = [action("user-plus", "Nouveau responsable", () => inviteAdmin(id, name))];
        if (typeof institution.kid === "string" && institution.kid !== "") {
            actions.push(action("key", "Renouveler le cachet", () => rotateKey(id, name, true)));
        }
        actions.push(action("player-pause", "Suspendre", () => changeStatus(id, name, "SUSPENDED")));
        return actions;
    }
    return [action("player-play", "Réactiver", () => changeStatus(id, name, "ACTIVE"))];
}

// ------------------------------------------------------------------ creation

function openForm() {
    clearLink(linkSlot);
    form.hidden = false;
    addButton.hidden = true;
    nameField.focus();
}

function closeForm() {
    form.reset();
    idEdited = false;
    for (const field of [nameField, idField, adminField]) {
        field.removeAttribute("aria-invalid");
    }
    say(formMessage, "");
    form.hidden = true;
    addButton.hidden = false;
}

addButton.addEventListener("click", openForm);
cancelButton.addEventListener("click", () => {
    closeForm();
    addButton.focus();
});

/** Suggests the short identifier from the name, until the user types one himself. */
nameField.addEventListener("input", () => {
    if (!idEdited) {
        idField.value = nameField.value.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase()
            .replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "").slice(0, 40).replace(/-+$/, "");
    }
});
idField.addEventListener("input", () => {
    idEdited = idField.value !== "";
});

form.addEventListener("submit", async (event) => {
    event.preventDefault();
    const name = nameField.value.trim().replace(/\s+/g, " ");
    const institutionId = idField.value.trim();
    const adminLogin = adminField.value.trim();
    const problem = !NAME.test(name) ? [nameField, "Saisissez le nom complet de l'établissement (2 à 120 caractères)."]
        : !ID.test(institutionId) || institutionId.includes("--")
            ? [idField, "L'identifiant court contient 2 à 40 minuscules, chiffres ou tirets."]
            : !LOGIN.test(adminLogin) ? [adminField, "L'identifiant du responsable contient 3 à 64 caractères "
                + "(lettres, chiffres, point, tiret, @)."] : null;
    for (const field of [nameField, idField, adminField]) {
        field.removeAttribute("aria-invalid");
    }
    if (problem !== null) {
        problem[0].setAttribute("aria-invalid", "true");
        say(formMessage, problem[1], "error");
        problem[0].focus();
        return;
    }
    createButton.disabled = true;
    const answer = await api("/platform/institutions", { method: "POST", json: { institutionId, name, adminLogin } });
    createButton.disabled = false;
    if (answer.ok && answer.data && answer.data.activation) {
        closeForm();
        say(notice, name + " a rejoint EburSeal.", "ok");
        showLink(linkSlot, answer.data.activation);
        load();
    } else if (answer.status === 409) {
        say(formMessage, "Cet établissement existe déjà, ou cet identifiant de responsable est déjà utilisé.", "error");
    } else if (answer.status === 400) {
        say(formMessage, "Ces informations ne sont pas acceptées : choisissez un autre identifiant.", "error");
    } else if (answer.status !== 401) {
        say(formMessage, answer.message, "error");
    }
});

// ------------------------------------------------------------------ actions on a row

async function inviteAdmin(id, name) {
    const login = await ask({
        title: "Nouveau responsable pour " + name,
        text: "Un lien d'invitation sera créé. Transmettez-le à la personne concernée.",
        confirm: "Créer le lien",
        field: {
            label: "Identifiant du responsable",
            check: (value) => LOGIN.test(value) ? "" : "3 à 64 caractères : lettres, chiffres, point, tiret, @."
        }
    });
    if (login === null) {
        return;
    }
    const answer = await api("/platform/institutions/" + encodeURIComponent(id) + "/admins",
        { method: "POST", json: { login } });
    if (answer.ok && answer.data) {
        say(notice, "");                       // an earlier error no longer applies
        showLink(linkSlot, answer.data);
        load();
    } else if (answer.status === 409) {
        say(notice, "Cet identifiant est déjà utilisé, ou une invitation est déjà en cours pour lui.", "error");
    } else if (answer.status === 400) {
        say(notice, "Cet identifiant n'est pas accepté : choisissez-en un autre.", "error");
    } else if (answer.status !== 401) {
        say(notice, answer.message, "error");
    }
}

async function renewInvitation(id, name, login, expired) {
    if (!expired) {
        const confirmed = await ask({
            title: "Créer un nouveau lien pour " + login + " ?",
            text: "Le lien envoyé précédemment pour devenir responsable de " + name
                + " ne fonctionnera plus. Utile si la personne l'a perdu.",
            confirm: "Créer un nouveau lien"
        });
        if (confirmed === null) {
            return;
        }
    }
    const answer = await api("/platform/institutions/" + encodeURIComponent(id) + "/invitations/"
        + encodeURIComponent(login) + "/renew", { method: "POST" });
    if (answer.ok && answer.data) {
        say(notice, "");
        showLink(linkSlot, answer.data);
        load();
    } else if (answer.status === 409) {
        say(notice, "Impossible : l'établissement est suspendu, ou la personne a déjà activé son compte.", "error");
        load();
    } else if (answer.status !== 401) {
        say(notice, answer.message, "error");
        load();
    }
}

async function cancelInvitation(id, name, login, expired) {
    const confirmed = await ask(expired ? {
        title: "Retirer l'invitation de " + login + " ?",
        text: "Elle a expiré sans être utilisée. Elle disparaîtra de la liste.",
        confirm: "Retirer"
    } : {
        title: "Retirer l'invitation de " + login + " ?",
        text: "Le lien envoyé pour devenir responsable de " + name + " ne fonctionnera plus. "
            + "Vous pourrez en créer un nouveau.",
        confirm: "Retirer l'invitation",
        cancel: "Garder l'invitation",
        danger: true
    });
    if (confirmed === null) {
        return;
    }
    const answer = await api("/platform/institutions/" + encodeURIComponent(id) + "/invitations/"
        + encodeURIComponent(login), { method: "DELETE" });
    if (answer.ok) {
        clearLink(linkSlot);
        say(notice, "L'invitation de " + login + " a été retirée.", "ok");
        load();
    } else if (answer.status !== 401) {
        say(notice, answer.message, "error");
    }
}

/** Creates or renews the institution's digital seal (POST /platform/institutions/{id}/key). */
async function rotateKey(id, name, renew) {
    const confirmed = await ask(renew ? {
        title: "Renouveler le cachet numérique de " + name + " ?",
        text: "Les prochains diplômes seront scellés avec un nouveau cachet. Les diplômes déjà émis "
            + "restent vérifiables. À faire chaque année, ou sans attendre si le cachet a pu être compromis.",
        confirm: "Renouveler"
    } : {
        title: "Créer le cachet numérique de " + name + " ?",
        text: "Il signera chaque diplôme émis par cet établissement. Il est gardé chiffré par EburSeal "
            + "et ne quitte jamais la plateforme.",
        confirm: "Créer le cachet"
    });
    if (confirmed === null) {
        return;
    }
    const answer = await api("/platform/institutions/" + encodeURIComponent(id) + "/key", { method: "POST" });
    if (answer.ok) {
        say(notice, renew ? "Cachet de " + name + " renouvelé. L'ancien reste valable pour vérifier les diplômes déjà émis."
            : "Cachet numérique de " + name + " créé : l'établissement peut émettre ses diplômes.", "ok");
        load();
    } else if (answer.status === 409) {
        say(notice, name + " est suspendu : réactivez-le avant de créer ou renouveler son cachet.", "error");
        load();
    } else if (answer.status !== 401) {
        say(notice, answer.message, "error");
    }
}

async function changeStatus(id, name, status) {
    const suspend = status === "SUSPENDED";
    const confirmed = await ask(suspend ? {
        title: "Suspendre " + name + " ?",
        text: "Ses membres ne pourront plus se connecter ni émettre de diplômes. "
            + "Les diplômes déjà émis resteront vérifiables.",
        confirm: "Suspendre",
        danger: true
    } : {
        title: "Réactiver " + name + " ?",
        text: "Ses membres pourront de nouveau se connecter et émettre des diplômes.",
        confirm: "Réactiver"
    });
    if (confirmed === null) {
        return;
    }
    const answer = await api("/platform/institutions/" + encodeURIComponent(id) + "/status",
        { method: "POST", json: { status } });
    if (answer.ok) {
        say(notice, suspend ? name + " a été suspendu. Ses membres ne peuvent plus se connecter."
            : name + " a été réactivé.", "ok");
        load();
    } else if (answer.status !== 401) {
        say(notice, answer.message, "error");
    }
}
