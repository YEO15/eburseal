/*
 * Shared front-end module (task 17): API calls, session, safe DOM building.
 * Imported by every page script (ES module: allowed by the CSP "script-src 'self'").
 *
 * Security rules:
 *  - the access token lives in MEMORY ONLY (no cookie, no browser storage):
 *    closing or reloading the tab logs out; a stolen disk or a malicious extension reading
 *    storage finds nothing;
 *  - the token is sent only to the API of our own domain, never to another origin;
 *  - the claims read from the token are used for DISPLAY only (which menu to show): every
 *    permission is checked again by the server;
 *  - text is always written with textContent (never parsed as HTML);
 *  - no server detail is ever displayed: only a generic message per status code.
 */

const TIMEOUT_MS = 15000;
const ROLE = /^[A-Z_]{1,32}$/;

/** https://api.<our domain>[:port]/api, from the page's own address (www. or bare domain). */
export const API_BASE = "https://api." + location.hostname.replace(/^www\./, "")
    + (location.port && location.port !== "443" ? ":" + location.port : "") + "/api";

// ------------------------------------------------------------------ session

let session = null;          // { token, subject, role, institution, expiresAt }
let expiryTimer = null;
const listeners = new Set();

/** Called with (user or null, reason) whenever the session starts or ends. */
export function onSessionChange(listener) {
    listeners.add(listener);
}

function notify(reason) {
    const user = currentUser();
    listeners.forEach((listener) => listener(user, reason));
}

/** What the interface may show about the logged-in user, or null. */
export function currentUser() {
    return session === null ? null
        : { subject: session.subject, role: session.role, institution: session.institution };
}

/** Starts a session from the login answer (task 18). Throws if the token is not ours. */
export function startSession(token, expiresInSeconds) {
    const claims = readClaims(token);
    const seconds = Number(expiresInSeconds);
    if (claims === null || !Number.isFinite(seconds) || seconds <= 0 || seconds > 3600) {
        throw new Error("invalid session");
    }
    clearTimeout(expiryTimer);
    session = { token, ...claims, expiresAt: Date.now() + seconds * 1000 };
    // Ended a little BEFORE the server's expiry: the user is never left with a dead token.
    expiryTimer = setTimeout(() => endSession("expired"), Math.max(0, seconds - 15) * 1000);
    notify("login");
}

/** Forgets the token (logout, expiry, 401). Reason: "logout", "expired" or "rejected". */
export function endSession(reason) {
    if (session === null) {
        return;
    }
    clearTimeout(expiryTimer);
    session = null;
    notify(reason);
}

/**
 * Reads the claims of a PASETO v4.public token: "v4.public." + base64url(message || 64-byte
 * signature) [+ "." + footer]. The signature is NOT checked here (the server does it):
 * these claims only choose what to display.
 */
function readClaims(token) {
    if (typeof token !== "string" || !token.startsWith("v4.public.") || token.length > 4096) {
        return null;
    }
    try {
        const body = token.slice("v4.public.".length).split(".")[0];
        const bytes = Uint8Array.from(atob(body.replace(/-/g, "+").replace(/_/g, "/")), (c) => c.charCodeAt(0));
        if (bytes.length <= 64) {
            return null;
        }
        const json = JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(bytes.slice(0, -64)));
        if (typeof json.sub !== "string" || typeof json.role !== "string" || !ROLE.test(json.role)) {
            return null;
        }
        return { subject: json.sub, role: json.role, institution: typeof json.inst === "string" ? json.inst : "" };
    } catch {
        return null;
    }
}

// ------------------------------------------------------------------ API calls

/** Generic messages, one per situation: never the server's own text. */
export const MESSAGES = {
    400: "Requête refusée : vérifiez les informations saisies.",
    401: "Session expirée ou identifiants incorrects : reconnectez-vous.",
    403: "Accès refusé.",
    404: "Élément introuvable.",
    409: "Cette opération n'est pas possible dans l'état actuel.",
    413: "Fichier trop volumineux.",
    503: "Le service est très sollicité : nouvelle tentative dans quelques secondes.",
    429: "Trop de tentatives : réessayez plus tard.",
    network: "Service indisponible : vérifiez votre connexion et réessayez.",
    server: "Erreur du service : réessayez plus tard."
};

/**
 * Calls the API. Resolves to { ok, status, data, message, retryAfter } and never throws:
 * a network error or a timeout gives status 0. A 401 on an authenticated call ends the session.
 *
 * @param {string} path      e.g. "/audit/integrity" (relative to API_BASE, never a full URL)
 * @param {object} options   { method, json, body, contentType, auth (default true),
 *                           as: "json" (default) or "blob" (an image), timeout in ms (uploads) }
 */
export async function api(path, { method = "GET", json, body, contentType, auth = true, as = "json",
    timeout = TIMEOUT_MS } = {}) {
    if (typeof path !== "string" || !path.startsWith("/") || path.startsWith("//")) {
        throw new Error("relative API path expected");
    }
    const headers = {};
    let payload = body;
    if (json !== undefined) {
        headers["Content-Type"] = "application/json";
        payload = JSON.stringify(json);
    } else if (contentType) {
        headers["Content-Type"] = contentType;
    }
    const sentToken = auth && session !== null ? session.token : null;
    if (sentToken !== null) {
        headers.Authorization = "Bearer " + sentToken;
    }
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), Math.min(Math.max(timeout, 1000), 120000));
    try {
        const response = await fetch(API_BASE + path, {
            method,
            headers,
            body: payload,
            credentials: "omit",
            cache: "no-store",
            redirect: "error",
            referrerPolicy: "no-referrer",
            signal: controller.signal
        });
        if (response.status === 401 && sentToken !== null) {
            endSession("rejected");
        }
        const retry = Number(response.headers.get("Retry-After"));
        let data = null;
        if (as === "blob" && response.ok) {
            data = await response.blob();
        } else if ((response.headers.get("Content-Type") || "").startsWith("application/json")) {
            try {
                data = await response.json();
            } catch {
                data = null;
            }
        }
        return {
            ok: response.ok,
            status: response.status,
            data: response.ok ? data : null,
            message: response.ok ? "" : (MESSAGES[response.status] || MESSAGES.server),
            retryAfter: Number.isFinite(retry) && retry > 0 ? retry : 0,
            headers: response.headers
        };
    } catch {
        return { ok: false, status: 0, data: null, message: MESSAGES.network, retryAfter: 0, headers: new Headers() };
    } finally {
        clearTimeout(timer);
    }
}

// ------------------------------------------------------------------ safe DOM

/**
 * Creates an element without ever parsing HTML: el("p", { text: "...", className: "x" }, child...).
 * Only "text", "className" and attributes listed in SAFE_ATTRIBUTES are accepted.
 */
const SAFE_ATTRIBUTES = new Set(["id", "for", "type", "name", "value", "role", "href", "colspan",
    "aria-label", "aria-live", "aria-current", "autocomplete", "required", "maxlength", "minlength",
    "pattern", "accept", "disabled", "hidden", "readonly", "placeholder", "spellcheck", "autocapitalize",
    "aria-describedby", "aria-invalid", "data-label", "tabindex", "checked"]);

export function el(tag, { text, className, ...attributes } = {}, ...children) {
    const node = document.createElement(tag);
    if (text !== undefined) {
        node.textContent = String(text);
    }
    if (className) {
        node.className = className;
    }
    for (const [name, value] of Object.entries(attributes)) {
        if (!SAFE_ATTRIBUTES.has(name)) {
            throw new Error("attribute not allowed: " + name);
        }
        if (name === "href" && !/^(#|\/(?!\/))/.test(String(value))) {
            throw new Error("only same-site links");          // no javascript: or external URL
        }
        node.setAttribute(name, String(value));
    }
    node.append(...children);
    return node;
}

/**
 * An icon of /icons.svg (same origin: no external resource, nothing to allow in the CSP).
 * Decorative only: always placed next to a text, hidden from screen readers.
 */
const ICON = /^[a-z0-9-]{1,32}$/;
const SVG = "http://www.w3.org/2000/svg";

export function icon(name) {
    if (!ICON.test(name)) {
        throw new Error("invalid icon name");
    }
    const svg = document.createElementNS(SVG, "svg");
    svg.setAttribute("class", "icon");
    svg.setAttribute("aria-hidden", "true");
    svg.setAttribute("focusable", "false");
    const use = document.createElementNS(SVG, "use");
    use.setAttribute("href", "/icons.svg#" + name);
    svg.append(use);
    return svg;
}

/** An image received from the API, as a data: address (the CSP allows data: images, not blob:). */
export function dataUrl(blob) {
    return new Promise((resolve, reject) => {
        const reader = new FileReader();
        reader.onload = () => resolve(String(reader.result));
        reader.onerror = () => reject(new Error("unreadable image"));
        reader.readAsDataURL(blob);
    });
}

/** Puts an icon in front of the text of an element that has none yet (static buttons, links). */
export function withIcon(node, name) {
    if (!(node.firstChild instanceof SVGElement)) {
        node.prepend(icon(name));
    }
    return node;
}

const NOTICE_ICONS = { ok: "circle-check", error: "alert-circle", info: "info-circle" };

/** Shows a message in a status element (role="status"), with a CSS class: ok, error, info. */
export function say(target, text, kind = "info") {
    target.className = "notice " + kind;
    target.replaceChildren();
    if (text !== "") {
        target.append(icon(NOTICE_ICONS[kind] || "info-circle"), document.createTextNode(text));
    }
    target.hidden = text === "";
}
