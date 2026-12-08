/*
 * Task 21: an issuer issues a whole promotion from the list of graduates (Excel or CSV).
 *  1. the diploma: title, promotion, date of issue (the same for everyone);
 *  2. the list: read in the browser, columns recognized (matricule, name, mention);
 *  3. the check: every line checked with the server's own rules, real previews;
 *  4. the issuance: two at a time, respecting the server's load (503 + Retry-After), pause and
 *     resume, then the sealed diplomas as ZIP files of 100 and a report.
 * The list never leaves the computer: each line is sent alone, to issue its diploma.
 */
import { api, currentUser, dataUrl, el, icon, say } from "./api.js";
import { readSheet, SheetError } from "./sheet.js";
import { ZipWriter } from "./zip.js";

// Same rules as the server (template/DiplomaText.java): a line refused here would be refused there.
const NAME = /^[\p{L}\p{M}][\p{L}\p{M} '’.-]{0,118}[\p{L}\p{M}.]$/u;
// The title is also signed (contract v5): letters, digits, space and . , ' ( ) - only, 120 at most.
const TITLE = /^[\p{L}\p{M}\p{N}][\p{L}\p{M}\p{N} .,'()-]{0,118}[\p{L}\p{M}\p{N}.)]$/u;
const MENTION = /^[\p{L}\p{M}][\p{L}\p{M} '’-]{0,38}[\p{L}\p{M}]$/u;
const HOLDER = /^[A-Z0-9][A-Z0-9._/-]{0,63}$/;
const SPACES = /[\s   ]+/g;
const PARALLEL = 2;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const PER_ZIP = 100;
const MAX_ATTEMPTS = 4;

/** Words a school uses in its column headers, without accents or punctuation. */
const COLUMNS = {
    holderId: ["matricule", "n matricule", "numero matricule", "numero etudiant", "n etudiant", "num etudiant",
        "code etudiant", "identifiant", "id etudiant", "ine", "numero"],
    name: ["nom et prenoms", "nom et prenom", "noms et prenoms", "nom prenoms", "nom prenom", "nom complet",
        "nom et prenoms de l etudiant", "etudiant", "diplome", "beneficiaire", "titulaire"],
    lastName: ["nom", "nom de famille", "noms"],
    firstName: ["prenoms", "prenom"],
    mention: ["mention", "appreciation", "mention obtenue"]
};
const STEPS = ["Diplôme", "Liste des diplômés", "Vérification", "Émission"];

const stepsList = document.getElementById("promo-steps");
const content = document.getElementById("promo-content");
const fileInput = document.getElementById("promo-file");
let notice = null;
let state = null;

/** Called by staff.js each time the view is shown. An issuance in progress is kept. */
export function showPromotion(noticeElement) {
    notice = noticeElement;
    if (state === null) {
        start();
    }
}

/**
 * Called when the session changes. The token lasts 15 minutes, a promotion may take longer: if a
 * session ends DURING an issuance, the issuance is paused and kept, and resumes when THE SAME
 * person logs in again in this tab. In every other case (logout, other person), the list and the
 * diplomas leave the page with the session.
 */
export function promotionSession(user, reason) {
    if (state === null) {
        return;
    }
    const queue = state.queue;
    const running = queue && !queue.finished && !queue.stopped;
    if (user === null && running && reason !== "logout") {
        queue.paused = true;
        queue.interrupted = true;
        return;
    }
    if (user !== null && running && queue.interrupted && user.subject === state.owner) {
        queue.interrupted = false;
        say(notice, "Vous êtes reconnecté : l'émission peut reprendre (bouton « Reprendre »).", "info");
        return;
    }
    if (user === null || user.subject !== state.owner) {
        resetPromotion();
    }
}

function resetPromotion() {
    if (state && state.queue) {
        state.queue.stopped = true;
    }
    state = null;
    content.replaceChildren();
    stepsList.replaceChildren();
}

window.addEventListener("beforeunload", (event) => {
    if (state && state.queue && !state.queue.finished) {
        event.preventDefault();                      // closing the tab would lose the diplomas
    }
});

function steps(current) {
    stepsList.replaceChildren(...STEPS.map((label, i) => {
        const item = el("li", { className: i < current ? "done" : "" },
            el("span", { className: "n" }, i < current ? icon("check") : String(i + 1)), label);
        if (i === current) {
            item.setAttribute("aria-current", "step");
        }
        return item;
    }));
}

async function start() {
    state = { owner: currentUser()?.subject, title: "", year: new Date().getFullYear(),
        issuedOn: new Date().toISOString().slice(0, 10) };
    const answer = await api("/institution/template");
    if (!answer.ok || !answer.data) {
        if (answer.status !== 401) {
            say(notice, answer.message, "error");
        }
        return;
    }
    if (!answer.data.configured) {
        steps(0);
        content.replaceChildren(el("div", { className: "empty" },
            el("span", { className: "empty-icon" }, icon("template")),
            el("h3", { text: "Le modèle de diplôme n'est pas encore prêt" }),
            el("p", { text: "Demandez au responsable de votre établissement de déposer votre modèle de diplôme "
                + "dans EburSeal. Vous pourrez ensuite émettre vos promotions." })));
        return;
    }
    stepDiploma();
}

// ------------------------------------------------------------------ 1. the diploma

function stepDiploma() {
    steps(0);
    const title = el("input", { id: "promo-title", type: "text", maxlength: "120", autocomplete: "off",
        placeholder: "Master Cybersécurité" });
    title.value = state.title;
    const year = el("input", { id: "promo-year", type: "number", autocomplete: "off" });
    year.value = String(state.year);
    year.min = "1950";
    year.max = "2100";
    const date = el("input", { id: "promo-date", type: "date" });
    date.value = state.issuedOn;
    const message = el("p", { role: "status", hidden: "" });
    const next = el("button", { type: "submit", className: "primary" }, "Continuer", icon("arrow-right"));
    const form = el("form", { className: "card" },
        el("h3", { text: "Le diplôme de cette promotion" }),
        el("div", { className: "form-grid" },
            el("div", {}, el("label", { for: "promo-title", text: "Intitulé du diplôme" }), title),
            el("div", {}, el("label", { for: "promo-year", text: "Promotion (année)" }), year),
            el("div", {}, el("label", { for: "promo-date", text: "Date de délivrance" }), date)),
        message,
        el("div", { className: "actions" }, next));
    form.noValidate = true;
    form.addEventListener("submit", (event) => {
        event.preventDefault();
        const t = clean(title.value).replace(/’/g, "'");   // the signed title uses the plain apostrophe
        const y = Number(year.value);
        if (!TITLE.test(t)) {
            say(message, "Saisissez l'intitulé du diplôme : lettres, chiffres, espaces et . , ' ( ) - seulement, 120 caractères au plus.", "error");
            title.focus();
        } else if (!Number.isInteger(y) || y < 1950 || y > 2100) {
            say(message, "Saisissez l'année de la promotion, par exemple " + new Date().getFullYear() + ".", "error");
            year.focus();
        } else if (!/^\d{4}-\d{2}-\d{2}$/.test(date.value)) {
            say(message, "Choisissez la date de délivrance.", "error");
            date.focus();
        } else {
            state.title = t;
            state.year = y;
            state.issuedOn = date.value;
            stepList();
        }
    });
    content.replaceChildren(form);
    title.focus();
}

// ------------------------------------------------------------------ 2. the list

function stepList() {
    steps(1);
    const zone = el("div", { className: "dropzone", role: "button", tabindex: "0",
        "aria-label": "Déposer la liste des diplômés" },
    el("span", { className: "empty-icon" }, icon("table")),
    el("h3", { text: "Déposez la liste des diplômés" }),
    el("p", { text: "Le fichier Excel (.xlsx) ou CSV exporté de votre logiciel de scolarité : une ligne par "
        + "diplômé, avec au moins le matricule et le nom. La mention est facultative." }),
    el("p", { className: "muted", text: "Glissez le fichier ici ou cliquez pour le choisir." }));
    zone.addEventListener("click", () => fileInput.click());
    zone.addEventListener("keydown", (event) => {
        if (event.key === "Enter" || event.key === " ") {
            event.preventDefault();
            fileInput.click();
        }
    });
    zone.addEventListener("dragover", (event) => {
        event.preventDefault();
        zone.classList.add("over");
    });
    zone.addEventListener("dragleave", () => zone.classList.remove("over"));
    zone.addEventListener("drop", (event) => {
        event.preventDefault();
        zone.classList.remove("over");
        if (event.dataTransfer.files.length > 0) {
            load(event.dataTransfer.files[0]);
        }
    });
    const back = el("button", { type: "button", className: "ghost" }, icon("arrow-left"), "Retour");
    back.addEventListener("click", stepDiploma);
    content.replaceChildren(zone, el("div", { className: "actions" }, back));
}

fileInput.addEventListener("change", () => {
    if (fileInput.files.length > 0) {
        load(fileInput.files[0]);
    }
    fileInput.value = "";
});

async function load(file) {
    let sheet;
    try {
        sheet = await readSheet(file);
    } catch (error) {
        say(notice, error instanceof SheetError ? error.message
            : "Ce fichier n'a pas pu être lu. Enregistrez-le en .xlsx ou en .csv et réessayez.", "error");
        return;
    }
    say(notice, "");
    state.file = file.name;
    state.sheet = sheet;
    state.columns = recognize(sheet.headers);
    stepColumns();
}

function normalize(header) {
    return header.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase().replace(/[^a-z0-9]+/g, " ").trim();
}

/** Which column holds what: exact words first, then a header that starts with them. */
function recognize(headers) {
    const keys = headers.map(normalize);
    const find = (words, taken) => {
        for (const word of words) {
            const i = keys.findIndex((k, n) => k === word && !taken.includes(n));
            if (i >= 0) {
                return i;
            }
        }
        for (const word of words) {
            const i = keys.findIndex((k, n) => k.startsWith(word + " ") && !taken.includes(n));
            if (i >= 0) {
                return i;
            }
        }
        return -1;
    };
    const taken = [];
    const pick = (words) => {
        const i = find(words, taken);
        if (i >= 0) {
            taken.push(i);
        }
        return i;
    };
    const holderId = pick(COLUMNS.holderId);
    const name = pick(COLUMNS.name);
    const mention = pick(COLUMNS.mention);
    const lastName = name < 0 ? pick(COLUMNS.lastName) : -1;
    const firstName = name < 0 ? pick(COLUMNS.firstName) : -1;
    return { holderId, name, lastName, firstName, mention };
}

function stepColumns() {
    steps(1);
    const headers = state.sheet.headers;
    const c = state.columns;
    const select = (id, label, value, optional) => {
        const s = el("select", { id });
        s.append(el("option", { value: "-1", text: optional ? "Aucune" : "Choisir une colonne" }),
            ...headers.map((h, i) => el("option", { value: String(i), text: h || "Colonne " + (i + 1) })));
        s.value = String(value);
        return el("div", {}, el("label", { for: id, text: label }), s);
    };
    const splitName = c.name < 0 && c.lastName >= 0;
    const fields = [select("map-holder", "Matricule", c.holderId, false)];
    if (splitName) {
        fields.push(select("map-last", "Nom", c.lastName, false), select("map-first", "Prénoms", c.firstName, true));
    } else {
        fields.push(select("map-name", "Nom et prénoms", c.name, false));
    }
    fields.push(select("map-mention", "Mention", c.mention, true));
    const found = [["Matricule", c.holderId], ["Nom et prénoms", splitName ? c.lastName : c.name],
        ["Mention", c.mention]];
    const message = el("p", { role: "status", hidden: "" });
    const next = el("button", { type: "button", className: "primary" }, "Vérifier la liste", icon("arrow-right"));
    const back = el("button", { type: "button", className: "ghost" }, icon("arrow-left"), "Autre fichier");
    back.addEventListener("click", stepList);
    next.addEventListener("click", () => {
        const value = (id) => {
            const node = document.getElementById(id);
            return node ? Number(node.value) : -1;
        };
        const columns = { holderId: value("map-holder"), name: value("map-name"), lastName: value("map-last"),
            firstName: value("map-first"), mention: value("map-mention") };
        if (columns.holderId < 0 || (columns.name < 0 && columns.lastName < 0)) {
            say(message, "Indiquez au moins la colonne du matricule et celle du nom.", "error");
            return;
        }
        state.columns = columns;
        stepCheck();
    });
    content.replaceChildren(el("div", { className: "card" },
        el("h3", {}, icon("table"), " " + state.file + " · " + state.sheet.rows.length
            + (state.sheet.rows.length > 1 ? " lignes" : " ligne")),
        el("div", { className: "chips" }, ...found.map(([label, i]) => i >= 0
            ? el("span", { className: "chip-ok" }, icon("check"), label + " : " + headers[i])
            : el("span", { className: "chip-ko" }, icon("alert-circle"), label + " : non trouvée"))),
        el("p", { className: "muted", text: "Vérifiez les colonnes reconnues ; corrigez-les si besoin." }),
        el("div", { className: "mapping" }, ...fields),
        message,
        el("div", { className: "actions" }, next, back)));
}

// ------------------------------------------------------------------ 3. the check

function clean(value) {
    return String(value ?? "").normalize("NFC").replace(SPACES, " ").trim();
}

function holderOf(value) {
    return String(value ?? "").normalize("NFKC").replace(SPACES, "").toUpperCase();
}

/** Every line, with the reason it cannot be issued, if any. Line numbers are the spreadsheet's. */
function lines() {
    const c = state.columns;
    const seen = new Map();
    return state.sheet.rows.map((row, i) => {
        const cell = (n) => (n >= 0 ? row[n] ?? "" : "");
        const name = c.name >= 0 ? clean(cell(c.name)) : clean(cell(c.lastName) + " " + cell(c.firstName));
        const holderId = holderOf(cell(c.holderId));
        const mention = clean(cell(c.mention));
        const line = { number: i + 2, name, holderId, mention, problem: "" };
        if (holderId === "") {
            line.problem = "matricule vide";
        } else if (!HOLDER.test(holderId)) {
            line.problem = "matricule non valable (lettres, chiffres, tirets)";
        } else if (name === "") {
            line.problem = "nom vide";
        } else if (!NAME.test(name)) {
            line.problem = "nom avec des caractères non admis";
        } else if (mention !== "" && !MENTION.test(mention)) {
            line.problem = "mention non valable";
        } else if (seen.has(holderId)) {
            line.problem = "matricule déjà présent ligne " + seen.get(holderId);
        }
        if (holderId !== "" && !seen.has(holderId)) {
            seen.set(holderId, line.number);
        }
        return line;
    });
}

async function stepCheck() {
    steps(2);
    const all = lines();
    const ready = all.filter((l) => l.problem === "");
    const wrong = all.filter((l) => l.problem !== "");
    state.ready = ready;
    const thumbs = el("div", { className: "thumbs" });
    const issue = el("button", { type: "button", className: "primary" }, icon("shield-check"),
        "Émettre " + ready.length + (ready.length > 1 ? " diplômes" : " diplôme"));
    issue.disabled = ready.length === 0;
    issue.addEventListener("click", stepIssue);
    const back = el("button", { type: "button", className: "ghost" }, icon("arrow-left"), "Corriger la liste");
    back.addEventListener("click", stepList);
    content.replaceChildren(el("div", { className: "card" },
        el("h3", { text: state.title + " · Promotion " + state.year }),
        el("div", { className: "summary" },
            el("div", { className: "stat" }, el("div", { className: "v", text: String(ready.length) }),
                el("div", { className: "l", text: "prêts à émettre" })),
            el("div", { className: "stat" + (wrong.length ? " ko" : "") },
                el("div", { className: "v", text: String(wrong.length) }),
                el("div", { className: "l", text: wrong.length > 1 ? "lignes à corriger" : "ligne à corriger" }))),
        wrong.length === 0 ? document.createTextNode("")
            : el("div", {},
                el("p", { className: "muted", text: "Ces lignes ne seront pas émises. Corrigez-les dans votre fichier "
                    + "puis déposez-le à nouveau, ou émettez d'abord les autres." }),
                el("ul", { className: "problems" }, ...wrong.slice(0, 200).map((l) => el("li", {},
                    el("span", { className: "line", text: "Ligne " + l.number }),
                    el("span", { text: (l.name || l.holderId || "—") + " : " + l.problem }))))),
        el("h3", { text: "Aperçu des premiers diplômes" }),
        thumbs,
        el("p", { className: "privacy" }, icon("lock"),
            "Les noms servent à remplir les diplômes, puis ne sont pas conservés par EburSeal."),
        el("div", { className: "actions" }, issue, back)));
    for (const line of ready.slice(0, 3)) {
        const answer = await api("/institution/template/preview", { method: "POST", as: "blob", json: { text: {
            name: line.name, title: state.title, mention: line.mention, issuedOn: state.issuedOn, holderId: line.holderId
        } } });
        if (answer.ok && answer.data && content.contains(thumbs)) {
            const image = el("img");
            image.alt = "Diplôme de " + line.name;
            image.src = await dataUrl(answer.data);
            thumbs.append(el("figure", {}, image, el("figcaption", { text: line.name })));
        }
    }
}

// ------------------------------------------------------------------ 4. the issuance

function stepIssue() {
    steps(3);
    const queue = { todo: [...state.ready], done: [], failed: [], already: [], running: 0, paused: false, stopped: false,
        finished: false, waitUntil: 0, zip: new ZipWriter(), parts: [], started: Date.now() };
    state.queue = queue;
    const bar = el("span");
    const counts = el("span");
    const eta = el("span");
    const status = el("p", { role: "status", className: "muted" });
    const pause = el("button", { type: "button", className: "ghost" }, icon("player-pause"), "Mettre en pause");
    const downloads = el("div", { className: "downloads" });
    const failedList = el("ul", { className: "problems", hidden: "" });
    const retry = el("button", { type: "button", className: "ghost", hidden: "" }, icon("refresh"), "Réessayer les échecs");
    const report = el("button", { type: "button", className: "ghost", hidden: "" }, icon("file-spreadsheet"),
        "Télécharger le rapport");
    pause.addEventListener("click", () => {
        if (queue.interrupted) {
            return;                                  // log in again first
        }
        queue.paused = !queue.paused;
        if (!queue.paused) {
            pump();
        }
        render();
    });
    retry.addEventListener("click", () => {
        queue.todo.push(...queue.failed.map((f) => f.line));
        queue.failed = [];
        queue.finished = false;
        pump();
        render();
    });
    report.addEventListener("click", () => save(reportCsv(queue), "rapport-" + slug(state.title) + "-" + state.year + ".csv"));
    content.replaceChildren(el("div", { className: "card" },
        el("h3", { text: state.title + " · Promotion " + state.year }),
        el("div", { className: "progress-line" }, counts, eta),
        el("div", { className: "progress" }, bar),
        status,
        el("div", { className: "actions" }, pause, retry, report),
        downloads,
        failedList,
        el("p", { className: "privacy" }, icon("info-circle"),
            "Gardez cette page ouverte jusqu'à la fin : les diplômes sont préparés dans votre navigateur.")));

    function render() {
        const total = queue.done.length + queue.failed.length + queue.already.length + queue.todo.length + queue.running;
        const finished = queue.done.length + queue.failed.length + queue.already.length;
        bar.style.width = (total ? Math.round(100 * finished / total) : 100) + "%";
        counts.textContent = queue.done.length + " / " + total + " diplômes scellés"
            + (queue.already.length ? " · " + queue.already.length + " déjà émis" : "")
            + (queue.failed.length ? " · " + queue.failed.length + " en échec" : "");
        const elapsed = (Date.now() - queue.started) / 1000;
        const left = queue.todo.length + queue.running;
        eta.textContent = queue.done.length >= 3 && left > 0
            ? "environ " + Math.max(1, Math.round(elapsed / queue.done.length * left / 60)) + " min restantes" : "";
        status.textContent = queue.interrupted ? "Votre session a expiré : reconnectez-vous, puis reprenez l'émission."
            : queue.paused ? "En pause."
            : queue.waitUntil > Date.now() ? "Le service est très sollicité : reprise automatique dans quelques secondes."
                : queue.finished ? (queue.failed.length ? "Terminé, avec des échecs : vous pouvez les réessayer."
                    : queue.already.length ? "Terminé. Certains diplômes avaient déjà été émis : voir la liste ci-dessous."
                        : "Terminé. Tous les diplômes sont scellés.") : "Scellement en cours…";
        pause.hidden = queue.finished;
        pause.replaceChildren(icon(queue.paused ? "player-play" : "player-pause"),
            queue.paused ? "Reprendre" : "Mettre en pause");
        retry.hidden = !queue.finished || queue.failed.length === 0;
        report.hidden = !queue.finished;
        failedList.hidden = queue.failed.length + queue.already.length === 0;
        failedList.replaceChildren(...[...queue.already.map((a) => ({ line: a.line, reason: ALREADY }))
            , ...queue.failed].map((f) => el("li", {},
            el("span", { className: "line", text: "Ligne " + f.line.number }),
            el("span", { text: f.line.name + " : " + f.reason }))));
    }

    async function seal(line) {
        for (let attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            const answer = await api("/diplomas", { method: "POST", as: "blob", timeout: 90000, json: {
                name: line.name, title: state.title, mention: line.mention || undefined,
                year: state.year, issuedOn: state.issuedOn, holderId: line.holderId
            } });
            if (queue.stopped) {
                return null;
            }
            if (answer.ok && answer.data) {
                return { blob: answer.data, diplomaId: answer.headers.get("Diploma-Id") || "",
                    copyId: answer.headers.get("Copy-Id") || "" };
            }
            if (answer.status === 503 || answer.status === 429 || answer.status === 0) {
                // Busy server (task 27) or network: wait as asked, then try again.
                const seconds = answer.retryAfter || Math.min(30, 2 ** attempt);
                queue.waitUntil = Date.now() + seconds * 1000;
                render();
                await new Promise((resolve) => setTimeout(resolve, seconds * 1000));
                continue;
            }
            if (answer.status === 401) {
                queue.paused = true;
                throw new Failure("session terminée : reconnectez-vous puis reprenez");
            }
            if (answer.status === 409) {
                // Contract v5: same holder, title and year already issued; the server names that diploma.
                const existing = answer.headers.get("Diploma-Id") || "";
                if (UUID.test(existing)) {
                    throw new Duplicate(existing);
                }
                // Without Diploma-Id: no template, or no digital seal (signing key) for the institution.
                queue.paused = true;
                throw new Failure("émission impossible pour votre établissement pour l'instant : "
                    + "contactez l'administrateur EburSeal");
            }
            throw new Failure(answer.status === 400 ? "refusée par le serveur : vérifiez cette ligne"
                : "erreur du service");
        }
        throw new Failure("service indisponible, réessayez plus tard");
    }

    async function worker() {
        while (!queue.paused && !queue.stopped && queue.todo.length > 0) {
            const line = queue.todo.shift();
            queue.running++;
            render();
            try {
                const sealed = await seal(line);
                if (sealed === null) {
                    return;
                }
                queue.done.push({ line, ...sealed });
                await queue.zip.add(fileName(line), sealed.blob);
                if (queue.zip.count === PER_ZIP) {
                    closeZip();
                }
            } catch (error) {
                if (error instanceof Duplicate) {
                    queue.already.push({ line, diplomaId: error.diplomaId });   // not an error: never retried
                } else if (queue.paused) {
                    queue.todo.unshift(line);            // session ended: done again after the new login
                } else {
                    queue.failed.push({ line, reason: error instanceof Failure ? error.message : "erreur inattendue" });
                }
            } finally {
                queue.running--;
            }
            render();
        }
        if (queue.running === 0 && queue.todo.length === 0 && !queue.stopped) {
            if (queue.zip.count > 0) {
                closeZip();
            }
            queue.finished = true;
            render();
        }
    }

    function closeZip() {
        const zip = queue.zip.finish();
        const first = queue.parts.length * PER_ZIP + 1;
        const last = first + queue.zip.count - 1;
        queue.parts.push(zip);
        queue.zip = new ZipWriter();
        const name = "diplomes-" + slug(state.title) + "-" + state.year + "-" + queue.parts.length + ".zip";
        const button = el("button", { type: "button", className: "primary" }, icon("download"),
            "Diplômes " + first + " à " + last);
        button.addEventListener("click", () => save(zip, name));
        downloads.append(button);
    }

    function pump() {
        const workers = Math.min(PARALLEL, queue.todo.length) - queue.running;
        for (let i = 0; i < workers; i++) {
            worker();
        }
    }

    render();
    pump();
}

class Failure extends Error {
}

/** The diploma was already issued (same holder, title and year): a new copy is asked from "Diplômes émis". */
class Duplicate extends Error {
    constructor(diplomaId) {
        super("already issued");
        this.diplomaId = diplomaId;
    }
}

const ALREADY = "déjà émis : demandez une nouvelle copie depuis « Diplômes émis »";

function fileName(line) {
    return String(line.number).padStart(4, "0") + "_" + slug(line.holderId) + "_" + slug(line.name).slice(0, 60) + ".pdf";
}

function slug(value) {
    return String(value).normalize("NFD").replace(/\p{M}/gu, "").replace(/[^A-Za-z0-9-]+/g, "_")
        .replace(/^_+|_+$/g, "") || "x";
}

/** The report, for the school's records: one line per diploma (semicolons and BOM: opens in Excel). */
function reportCsv(queue) {
    const quote = (v) => "\"" + String(v).replace(/"/g, "\"\"") + "\"";
    const rows = [["Ligne", "Matricule", "Nom et prénoms", "État", "Identifiant du diplôme", "Numéro de copie"]];
    for (const d of queue.done) {
        rows.push([d.line.number, d.line.holderId, d.line.name, "Scellé", d.diplomaId, d.copyId]);
    }
    for (const a of queue.already) {
        rows.push([a.line.number, a.line.holderId, a.line.name, "Déjà émis (nouvelle copie depuis « Diplômes émis »)", a.diplomaId, ""]);
    }
    for (const f of queue.failed) {
        rows.push([f.line.number, f.line.holderId, f.line.name, "Échec : " + f.reason, "", ""]);
    }
    rows.sort((a, b) => (a[0] === "Ligne" ? -1 : b[0] === "Ligne" ? 1 : a[0] - b[0]));
    // A cell starting with = + - @ would be a formula in Excel: neutralized (CSV injection).
    const safe = (v) => (/^[=+\-@\t\r]/.test(String(v)) ? "'" + v : v);
    return new Blob(["﻿" + rows.map((r) => r.map((v) => quote(safe(v))).join(";")).join("\r\n")],
        { type: "text/csv;charset=utf-8" });
}

/** Saves a file made in the page (the address is released right after). */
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
