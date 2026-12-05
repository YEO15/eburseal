/*
 * Task 20: an institution's administrator and his team (API: /institution/staff, task 16).
 * The server decides the institution from the token: this page never sends it.
 */
import { api, el, icon, say, withIcon } from "./api.js";
import { action, ask, clearLink, emptyState, expiredBanner, invitationState, pill, searchFor, showLink, table }
    from "./ui.js";

const LOGIN = /^[A-Za-z0-9._@-]{3,64}$/;
const FUNCTIONS = { INSTITUTION_ADMIN: "Responsable", ISSUER: "Émission des diplômes" };

const content = document.getElementById("team-content");
const linkSlot = document.getElementById("team-link");
const inviteButton = withIcon(document.getElementById("team-invite"), "user-plus");
let notice = null;

/** Called by staff.js each time the view is shown. */
export function showTeam(noticeElement) {
    notice = noticeElement;
    load();
}

/** Called at logout: nothing of the previous session stays on screen. */
export function resetTeam() {
    clearLink(linkSlot);
    content.replaceChildren();
}

async function load() {
    const answer = await api("/institution/staff");
    const data = answer.data;
    if (!answer.ok || !data || !Array.isArray(data.accounts) || !Array.isArray(data.invitations)) {
        if (answer.status !== 401) {
            say(notice, answer.message, "error");
        }
        return;
    }
    render(data.accounts, data.invitations);
}

function render(accounts, invitations) {
    const issuers = accounts.filter((a) => a.role === "ISSUER");
    if (issuers.length === 0 && invitations.length === 0) {
        const first = el("button", { type: "button", className: "primary" }, "Inviter une personne");
        first.addEventListener("click", invite);
        content.replaceChildren(emptyState("users", "Invitez la première personne de votre équipe",
            "Elle recevra un lien pour créer son mot de passe et pourra ensuite émettre les diplômes "
            + "de votre établissement.", withIcon(first, "user-plus")));
        return;
    }
    // The administrators first, then the issuers, each by identifier (the server sorts by identifier).
    const ordered = [...accounts].sort((a, b) => (a.role === "ISSUER") - (b.role === "ISSUER"));
    const rows = ordered.map((a) => ({
        cells: [String(a.login), FUNCTIONS[a.role] || "Membre", pill(a.status)],
        actions: a.role !== "ISSUER" ? []
            : a.status === "ACTIVE" ? [action("user-off", "Désactiver", () => changeStatus(String(a.login), "DISABLED"))]
                : [action("user-check", "Réactiver", () => changeStatus(String(a.login), "ACTIVE"))],
        search: String(a.login)
    })).concat(invitations.map((i) => {
        const login = String(i.login);
        const state = invitationState(i);
        // Administrators' links belong to the platform administrator: shown, not managed here.
        const mine = i.role === "ISSUER";
        const renew = state.expired
            ? action("send", "Renvoyer", () => renewLink(login, true))
            : action("refresh", "Nouveau lien", () => renewLink(login, false));
        if (state.expired) {
            renew.classList.add("strong");
        }
        return {
            cells: [login, FUNCTIONS[i.role] || "Membre",
                el("div", {}, pill(state.status), el("span", { className: "sub", text: state.detail }))],
            actions: mine ? [renew, action("trash", "Retirer", () => cancel(login, state.expired))] : [],
            search: login,
            expired: state.expired
        };
    }));
    const list = table(["Identifiant", "Fonction", "État"], rows);
    rows.forEach((row, n) => list.tBodies[0].rows[n].classList.toggle("expired", row.expired === true));
    const expired = invitations.filter((i) => i.role === "ISSUER" && invitationState(i).expired).length;
    content.replaceChildren(
        expiredBanner(expired, () => list.querySelector("tr.expired button")?.focus()),
        searchFor(list, "Rechercher une personne"), list,
        el("p", { className: "footnote" }, icon("info-circle"),
            "Une invitation est valable 3 jours. Expirée, elle reste visible 30 jours puis disparaît."));
}

// ------------------------------------------------------------------ actions

async function invite() {
    const login = await ask({
        title: "Inviter une personne",
        text: "Un lien d'invitation sera créé. Transmettez-le à la personne concernée : "
            + "elle choisira son mot de passe et pourra émettre les diplômes de votre établissement.",
        confirm: "Créer le lien",
        field: {
            label: "Identifiant de la personne",
            check: (value) => LOGIN.test(value) ? "" : "3 à 64 caractères : lettres, chiffres, point, tiret, @."
        }
    });
    if (login === null) {
        return;
    }
    const answer = await api("/institution/staff/invitations", { method: "POST", json: { login } });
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

async function changeStatus(login, status) {
    const disable = status === "DISABLED";
    const confirmed = await ask(disable ? {
        title: "Désactiver " + login + " ?",
        text: "Cette personne perd l'accès immédiatement. Les diplômes qu'elle a émis restent valables.",
        confirm: "Désactiver",
        danger: true
    } : {
        title: "Réactiver " + login + " ?",
        text: "Cette personne pourra de nouveau se connecter et émettre des diplômes.",
        confirm: "Réactiver"
    });
    if (confirmed === null) {
        return;
    }
    const answer = await api("/institution/staff/accounts/" + encodeURIComponent(login) + "/status",
        { method: "POST", json: { status } });
    if (answer.ok) {
        say(notice, disable ? login + " a été désactivé." : login + " a été réactivé.", "ok");
        load();
    } else if (answer.status !== 401) {
        say(notice, answer.message, "error");
    }
}

/** A new link for the same person: "Renvoyer" (expired) or "Nouveau lien" (lost link). */
async function renewLink(login, expired) {
    if (!expired) {
        const confirmed = await ask({
            title: "Créer un nouveau lien pour " + login + " ?",
            text: "Le lien envoyé précédemment ne fonctionnera plus. Utile si la personne l'a perdu.",
            confirm: "Créer un nouveau lien"
        });
        if (confirmed === null) {
            return;
        }
    }
    const answer = await api("/institution/staff/invitations/" + encodeURIComponent(login) + "/renew", { method: "POST" });
    if (answer.ok && answer.data) {
        say(notice, "");
        showLink(linkSlot, answer.data);
        load();
    } else if (answer.status === 409) {
        say(notice, "Cet identifiant est déjà utilisé : la personne a peut-être déjà activé son compte.", "error");
        load();
    } else if (answer.status !== 401) {
        say(notice, answer.message, "error");
        load();
    }
}

async function cancel(login, expired) {
    const confirmed = await ask(expired ? {
        title: "Retirer l'invitation de " + login + " ?",
        text: "Elle a expiré sans être utilisée. Elle disparaîtra de la liste.",
        confirm: "Retirer"
    } : {
        title: "Retirer l'invitation de " + login + " ?",
        text: "Le lien envoyé ne fonctionnera plus. Vous pourrez en créer un nouveau.",
        confirm: "Retirer l'invitation",
        cancel: "Garder l'invitation",
        danger: true
    });
    if (confirmed === null) {
        return;
    }
    const answer = await api("/institution/staff/invitations/" + encodeURIComponent(login), { method: "DELETE" });
    if (answer.ok) {
        clearLink(linkSlot);
        say(notice, "L'invitation de " + login + " a été retirée.", "ok");
        load();
    } else if (answer.status !== 401) {
        say(notice, answer.message, "error");
    }
}

inviteButton.addEventListener("click", invite);
