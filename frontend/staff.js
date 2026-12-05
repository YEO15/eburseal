/*
 * Professional area (task 17): one page, one view per role, hash routing (#/issuer, #/admin...).
 * Single page on purpose: the token stays in memory while the user moves between views; a
 * reload or a new tab asks to log in again (no storage of the token, see api.js).
 * The views only hide what a role cannot use: every call is authorized by the server.
 */
import { api, currentUser, endSession, onSessionChange, say } from "./api.js";

/** Views and the roles allowed to see them; the first allowed view is the role's home. */
const VIEWS = {
    login: [],
    issuer: ["ISSUER"],
    institution: ["INSTITUTION_ADMIN"],
    admin: ["ADMINISTRATEUR"],
    audit: ["AUDITEUR"]
};
const LABELS = { issuer: "Diplômes", institution: "Émetteurs", admin: "Établissements", audit: "Audit" };
const ROLE_NAMES = {
    ISSUER: "émetteur", INSTITUTION_ADMIN: "responsable d'établissement",
    ADMINISTRATEUR: "administrateur", AUDITEUR: "auditeur", UTILISATEUR: "utilisateur"
};

const nav = document.getElementById("nav");
const whoami = document.getElementById("whoami");
const logout = document.getElementById("logout");
const notice = document.getElementById("notice");

function allowed(view, user) {
    return user !== null && VIEWS[view] !== undefined && VIEWS[view].includes(user.role);
}

function homeOf(user) {
    return Object.keys(VIEWS).find((view) => allowed(view, user)) || "login";
}

/** Shows the view named in the address, or the right one if it is not allowed. */
function route() {
    const user = currentUser();
    const wanted = location.hash.replace(/^#\//, "");
    const view = user === null ? "login" : (allowed(wanted, user) ? wanted : homeOf(user));
    if (location.hash !== "#/" + view) {
        history.replaceState(null, "", "#/" + view);
    }
    for (const name of Object.keys(VIEWS)) {
        document.getElementById("view-" + name).hidden = name !== view;
    }
    for (const link of nav.querySelectorAll("a")) {
        if (link.getAttribute("href") === "#/" + view) {
            link.setAttribute("aria-current", "page");
        } else {
            link.removeAttribute("aria-current");
        }
    }
    if (user !== null && view === "login") {
        say(notice, "Aucun espace n'est disponible pour ce compte.", "error");
    }
}

function renderHeader(user) {
    nav.replaceChildren();
    if (user !== null) {
        for (const view of Object.keys(VIEWS).filter((v) => allowed(v, user))) {
            const link = document.createElement("a");
            link.href = "#/" + view;
            link.textContent = LABELS[view];
            nav.append(link);
        }
        whoami.textContent = user.subject + " (" + (ROLE_NAMES[user.role] || user.role)
            + (user.institution ? ", " + user.institution : "") + ")";
    } else {
        whoami.textContent = "";
    }
    nav.hidden = user === null;
    whoami.hidden = user === null;
    logout.hidden = user === null;
}

onSessionChange((user, reason) => {
    renderHeader(user);
    if (reason === "expired") {
        say(notice, "Session expirée : reconnectez-vous.", "info");
    } else if (reason === "rejected") {
        say(notice, "Session refusée par le serveur : reconnectez-vous.", "error");
    } else {
        say(notice, "");
    }
    route();
});

logout.addEventListener("click", () => endSession("logout"));
window.addEventListener("hashchange", route);

// --- Auditor view: integrity of the audit log (example of an authenticated call) -------------
const auditButton = document.getElementById("audit-check");
const auditResult = document.getElementById("audit-result");
auditButton.addEventListener("click", async () => {
    auditButton.disabled = true;
    say(auditResult, "Vérification en cours…", "info");
    const answer = await api("/audit/integrity");
    if (answer.ok && answer.data && answer.data.status === "INTACT") {
        say(auditResult, "Journal intact (" + Number(answer.data.entries) + " entrées).", "ok");
    } else if (answer.ok && answer.data) {
        say(auditResult, "Journal ALTÉRÉ : alerter immédiatement le responsable sécurité.", "error");
    } else {
        say(auditResult, answer.message, "error");
    }
    auditButton.disabled = false;
});

renderHeader(null);
route();
