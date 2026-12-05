/*
 * Task 19: activation page, opened from an invitation link "#/activation?token=...".
 * The token is in the fragment (never sent to the web server, so never in its logs). It is read
 * once, then removed from the address bar and from the browser history.
 */
import { api, say } from "./api.js";
import { sha3_224Hex } from "./sha3.js";

const TOKEN = /^[A-Za-z0-9_-]{43}$/;
const MIN_LENGTH = 12;

const form = document.getElementById("activation-form");
const password = document.getElementById("activation-password");
const confirmField = document.getElementById("activation-confirm");
const reveal = document.getElementById("activation-reveal");
const message = document.getElementById("activation-message");
const submit = document.getElementById("activation-submit");
let token = null;
let onDone = null;

/**
 * Takes the token out of the address ("#/activation?token=..." becomes "#/activation").
 * Returns true if the address was an activation link.
 */
export function takeActivationToken() {
    const match = /^#\/activation\?token=([^&]*)$/.exec(location.hash);
    if (match === null) {
        return false;
    }
    let value = "";
    try {
        value = decodeURIComponent(match[1]);
    } catch {
        value = "";
    }
    token = TOKEN.test(value) ? value : "";
    history.replaceState(null, "", "#/activation");
    return true;
}

/** True while there is a link to use (the view is useless without it). */
export function hasActivation() {
    return token !== null;
}

/** Called by staff.js when the view is shown; done(login) when the account is created. */
export function showActivation(done) {
    onDone = done;
    clearPasswords();
    if (token === "") {
        expired();
    } else {
        say(message, "");                           // a new link in a tab that showed an old one
        submit.disabled = false;
        password.focus();
    }
}

function expired() {
    say(message, "Ce lien n'est plus valable. Demandez-en un nouveau à votre responsable.", "error");
    submit.disabled = true;
}

function clearPasswords() {
    password.value = "";
    confirmField.value = "";
    password.type = "password";
    confirmField.type = "password";
    reveal.setAttribute("aria-pressed", "false");
    reveal.textContent = "Afficher";
}

reveal.addEventListener("click", () => {
    const shown = password.type === "text";
    password.type = shown ? "password" : "text";
    confirmField.type = password.type;
    reveal.setAttribute("aria-pressed", String(!shown));
    reveal.textContent = shown ? "Afficher" : "Masquer";
    password.focus();
});

form.addEventListener("submit", async (event) => {
    event.preventDefault();
    const chosen = password.value;
    if ([...chosen].length < MIN_LENGTH) {
        say(message, "Choisissez un mot de passe d'au moins " + MIN_LENGTH + " caractères.", "error");
        password.focus();
        return;
    }
    if (chosen !== confirmField.value) {
        say(message, "Les deux mots de passe ne sont pas identiques.", "error");
        confirmField.value = "";
        confirmField.focus();
        return;
    }
    clearPasswords();                               // the clear password is not kept in the page
    submit.disabled = true;
    say(message, "Activation…", "info");
    const answer = await api("/activation", {
        method: "POST",
        json: { token, password: sha3_224Hex(chosen) },
        auth: false
    });
    if (answer.ok && answer.data && typeof answer.data.login === "string") {
        token = null;
        say(message, "");
        submit.disabled = false;
        onDone(answer.data.login);
    } else if (answer.status === 404 || answer.status === 400) {
        token = "";
        expired();
    } else if (answer.status === 409) {
        token = "";
        say(message, "Cet identifiant est déjà utilisé. Demandez un nouveau lien à votre responsable.", "error");
    } else {
        say(message, answer.message, "error");
        submit.disabled = false;
    }
});
