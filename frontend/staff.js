/*
 * Professional area (task 17): one page, one view per role, hash routing (#/issuer, #/admin...).
 * Single page on purpose: the token stays in memory while the user moves between views; a
 * reload or a new tab asks to log in again (no storage of the token, see api.js).
 * The views only hide what a role cannot use: every call is authorized by the server.
 */
import { api, currentUser, endSession, icon, onSessionChange, say, startSession, withIcon } from "./api.js";
import { sha3_224Hex } from "./sha3.js";
import { hasActivation, showActivation, takeActivationToken } from "./activation.js";
import { resetInstitutions, showInstitutions } from "./institutions.js";
import { resetTeam, showTeam } from "./team.js";
import { resetTemplate, showTemplate } from "./template.js";
import { promotionSession, showPromotion } from "./promotion.js";
import { resetDiplomas, showDiplomas } from "./diplomas.js";

/** Views and the roles allowed to see them; the first allowed view is the role's home. */
const VIEWS = {
    login: [],
    activation: [],
    issuer: ["ISSUER"],
    institution: ["INSTITUTION_ADMIN"],
    template: ["INSTITUTION_ADMIN"],
    diplomas: ["ISSUER", "INSTITUTION_ADMIN"],
    admin: ["ADMINISTRATEUR"],
    audit: ["AUDITEUR"]
};
const LABELS = { issuer: "Émettre", institution: "Mon équipe", template: "Modèle de diplôme", diplomas: "Diplômes émis", admin: "Établissements",
    audit: "Audit" };
const NAV_ICONS = { issuer: "certificate", institution: "users", template: "template", diplomas: "list-check", admin: "building",
    audit: "shield-check" };
/** What happens when a view is shown (data loaded each time: always the current state). */
const ON_SHOW = {
    activation: () => showActivation(activated),
    admin: () => showInstitutions(notice),
    institution: () => showTeam(notice),
    template: () => showTemplate(notice),
    issuer: () => showPromotion(notice),
    diplomas: () => showDiplomas(notice)
};
let shownView = null;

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
    const wanted = location.hash.replace(/^#\//, "").replace(/\?.*$/, "");
    // An invitation link opens its page even if someone is already logged in on this tab.
    const view = wanted === "activation" && hasActivation() ? "activation"
        : user === null ? "login" : (allowed(wanted, user) ? wanted : homeOf(user));
    if (location.hash !== "#/" + view) {
        history.replaceState(null, "", "#/" + view);
    }
    for (const name of Object.keys(VIEWS)) {
        document.getElementById("view-" + name).hidden = name !== view;
    }
    document.body.dataset.view = view;          // the login view takes the whole screen (style.css)
    for (const link of nav.querySelectorAll("a")) {
        if (link.getAttribute("href") === "#/" + view) {
            link.setAttribute("aria-current", "page");
        } else {
            link.removeAttribute("aria-current");
        }
    }
    if (view === "login") {
        loginId.focus();
    }
    if (user !== null && view === "login") {
        say(notice, "Aucun espace n'est disponible pour ce compte.", "error");
    }
    if (view !== shownView) {
        shownView = view;
        if (ON_SHOW[view]) {
            ON_SHOW[view]();
        }
    }
}

/** The account was just created from an invitation link: on to the login, identifier filled in. */
function activated(login) {
    loginId.value = login;
    history.replaceState(null, "", "#/login");
    route();
    say(notice, "Compte activé. Connectez-vous avec votre nouveau mot de passe.", "ok");
    loginPassword.focus();
}

function renderHeader(user) {
    nav.replaceChildren();
    if (user !== null) {
        for (const view of Object.keys(VIEWS).filter((v) => allowed(v, user))) {
            const link = document.createElement("a");
            link.href = "#/" + view;
            link.append(icon(NAV_ICONS[view]), LABELS[view]);
            nav.append(link);
        }
        whoami.replaceChildren(icon("user-circle"), user.subject);
    } else {
        whoami.replaceChildren();
    }
    nav.hidden = user === null;
    whoami.hidden = user === null;
    logout.hidden = user === null;
}

onSessionChange((user, reason) => {
    if (user === null) {
        resetInstitutions();                        // nothing of the previous session stays on screen
        resetTeam();
        resetTemplate();
        resetDiplomas();
    }
    shownView = null;                               // the new session reloads its view
    renderHeader(user);
    if (reason === "expired") {
        say(notice, "Session expirée : reconnectez-vous.", "info");
    } else if (reason === "rejected") {
        say(notice, "Session refusée par le serveur : reconnectez-vous.", "error");
    } else {
        say(notice, "");
    }
    route();
    promotionSession(user, reason);          // after route(): its message must stay visible
});

withIcon(logout, "logout");
logout.addEventListener("click", () => endSession("logout"));
window.addEventListener("hashchange", () => {
    takeActivationToken();                          // a link pasted into an open tab
    route();
});

// --- Login (task 18) -------------------------------------------------------------------------
const LOGIN = /^[A-Za-z0-9._@-]{1,64}$/;          // same rule as the server
const loginForm = document.getElementById("login-form");
const loginId = document.getElementById("login-id");
const loginPassword = document.getElementById("login-password");
const loginSubmit = document.getElementById("login-submit");
const loginMessage = document.getElementById("login-message");

const loginReveal = document.getElementById("login-reveal");
loginReveal.addEventListener("click", () => {
    const shown = loginPassword.type === "text";
    loginPassword.type = shown ? "password" : "text";
    loginReveal.setAttribute("aria-pressed", String(!shown));
    loginReveal.textContent = shown ? "Afficher" : "Masquer";
    loginPassword.focus();
});

loginForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    const login = loginId.value.trim();
    const password = loginPassword.value;
    loginPassword.value = "";                       // the clear password is not kept in the page
    loginPassword.type = "password";
    loginReveal.setAttribute("aria-pressed", "false");
    loginReveal.textContent = "Afficher";
    if (!LOGIN.test(login) || password === "") {
        say(loginMessage, "Saisissez un identifiant valide et un mot de passe.", "error");
        return;
    }
    loginSubmit.disabled = true;
    say(loginMessage, "Connexion…", "info");
    const answer = await api("/auth/login", {
        method: "POST",
        json: { login, password: sha3_224Hex(password) },
        auth: false
    });
    if (answer.ok && answer.data && typeof answer.data.access_token === "string") {
        try {
            startSession(answer.data.access_token, answer.data.expires_in);
            say(loginMessage, "");
            loginId.value = "";
        } catch {
            say(loginMessage, "Réponse du serveur inattendue : réessayez.", "error");
        }
    } else if (answer.status === 401) {
        // Same message for an unknown account and a wrong password (no account enumeration).
        say(loginMessage, "Identifiant ou mot de passe incorrect.", "error");
    } else if (answer.status === 429) {
        const minutes = Math.max(1, Math.ceil(answer.retryAfter / 60));
        say(loginMessage, "Trop de tentatives : réessayez dans " + minutes + " min.", "error");
    } else {
        say(loginMessage, answer.message, "error");
    }
    loginSubmit.disabled = false;
});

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

takeActivationToken();
renderHeader(null);
route();
