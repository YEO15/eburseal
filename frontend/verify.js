/*
 * Public verification page (task 22): www.<domain>/ and the page opened by the QR code, /d/{id}.
 *
 * The visitor gives a photo, a scan or the PDF of a diploma; POST /api/verify (multipart, contract
 * v4 section 6) answers one verdict. The QR page reads GET /api/registry/{id} (section 7): it only
 * GUIDES, because a QR code can be copied onto a fake; the verdict is always the photo's.
 *
 * Security rules:
 *  - no session, no token, no cookie (credentials "omit"): this page is anonymous;
 *  - the file never leaves the browser except to our own API, and is not stored anywhere;
 *    its preview is a data: address (the CSP refuses blob:); a PDF is previewed through the
 *    JPEG it embeds, never by running a PDF reader;
 *  - every answer of the server is checked (type, length, known verdict) before display, and
 *    written with textContent only; an unexpected answer is treated as "indéterminé";
 *  - no server detail, no score, no recipient of the copy is ever shown (SR-DIM-08, SR-DIM-09);
 *  - the holder's name is never shown: the verifier compares the printed name with an ID card.
 */
import { api, el, icon, dataUrl, say, withIcon, MESSAGES } from "/api.js";

const MAX_BYTES = 10 * 1024 * 1024;          // contract v4 section 6
const VERIFY_TIMEOUT_MS = 60000;              // a photo on a slow mobile connection
const MIN_ANALYSIS_MS = 1200;                 // the steps stay readable even on a fast answer
const MIN_PICTURE_BYTES = 20 * 1024;          // smaller JPEGs in a PDF are logos, not a page
const QR_PATH = /^\/d\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\/?$/i;
const VERDICTS = new Set(["AUTHENTIC", "FORGED", "REVOKED", "UNDETERMINED"]);
const KINDS = [
    { type: "image/jpeg", magic: [0xff, 0xd8, 0xff] },
    { type: "image/png", magic: [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a] },
    { type: "application/pdf", magic: [0x25, 0x50, 0x44, 0x46, 0x2d] }        // %PDF-
];

const $ = (id) => document.getElementById(id);
const notice = $("pub-notice");
const views = { home: $("pub-home"), qr: $("pub-qr"), analyse: $("pub-analyse"), result: $("pub-result") };
const pickers = { camera: $("pick-camera"), file: $("pick-file") };

const DATE = new Intl.DateTimeFormat("fr-FR", { day: "numeric", month: "long", year: "numeric" });
const STAMP = new Intl.DateTimeFormat("fr-FR", { day: "numeric", month: "long", year: "numeric",
    hour: "2-digit", minute: "2-digit" });

let busy = false;
let lastPick = "file";
let qrRecord = null;                          // what the QR page showed, if the visitor came from it

// ------------------------------------------------------------------ views

function show(name) {
    for (const [key, node] of Object.entries(views)) {
        node.hidden = key !== name;
    }
    say(notice, "");
    window.scrollTo(0, 0);
}

function backHome() {
    pickers.camera.value = "";
    pickers.file.value = "";
    if (qrRecord !== null) {
        show("qr");
    } else {
        show("home");
    }
}

// ------------------------------------------------------------------ choosing the file

function pick(kind) {
    if (busy) {
        return;
    }
    lastPick = kind;
    pickers[kind].click();
}

/** "image/jpeg", "image/png", "application/pdf", or null: read from the first bytes, not the name. */
async function sniff(file) {
    const head = new Uint8Array(await file.slice(0, 8).arrayBuffer());
    const kind = KINDS.find(({ magic }) => magic.every((byte, i) => head[i] === byte));
    return kind ? kind.type : null;
}

async function accept(file) {
    if (busy || !file) {
        return;
    }
    if (file.size === 0) {
        say(notice, "Ce fichier est vide. Choisissez une photo, un scan ou un PDF.", "error");
        return;
    }
    if (file.size > MAX_BYTES) {
        say(notice, "Fichier trop lourd (10 Mo au maximum). Reprenez la photo en qualité standard.", "error");
        return;
    }
    const type = await sniff(file);
    if (type === null) {
        say(notice, "Format non reconnu. Choisissez une photo (JPEG ou PNG) ou un PDF.", "error");
        return;
    }
    await verify(file, type);
}

// ------------------------------------------------------------------ preview of the document

/**
 * The page of a PDF diploma as a picture, read from the file itself. A PDF issued by EburSeal is
 * ONE JPEG embedded as is (DiplomaPdf), so the browser shows exactly the pixels that are checked.
 * No PDF engine and nothing of the file is ever run: only the bytes between "stream" and
 * "endstream" of the largest DCTDecode image are kept, and only if they start and end like a
 * JPEG. Any other PDF (or a small image such as a logo): null, the PDF icon stays.
 */
async function pdfPicture(file) {
    const bytes = new Uint8Array(await file.arrayBuffer());
    const text = new TextDecoder("latin1").decode(bytes);      // one character per byte
    let best = null;
    for (let at = text.indexOf("/DCTDecode"); at !== -1; at = text.indexOf("/DCTDecode", at + 1)) {
        let start = text.indexOf("stream", at);
        let end = start === -1 ? -1 : text.indexOf("endstream", start + 6);
        if (end === -1) {
            break;
        }
        start += 6;
        if (bytes[start] === 0x0d) start++;
        if (bytes[start] === 0x0a) start++;
        while (end > start && (bytes[end - 1] === 0x0a || bytes[end - 1] === 0x0d)) end--;
        const jpeg = end - start > MIN_PICTURE_BYTES
            && bytes[start] === 0xff && bytes[start + 1] === 0xd8 && bytes[start + 2] === 0xff
            && bytes[end - 2] === 0xff && bytes[end - 1] === 0xd9;
        if (jpeg && (best === null || end - start > best.end - best.start)) {
            best = { start, end };
        }
    }
    return best === null ? null
        : dataUrl(new Blob([bytes.subarray(best.start, best.end)], { type: "image/jpeg" }));
}

async function preview(file, type) {
    const box = el("div", { className: "pub-doc-frame" });
    const page = type === "application/pdf" ? await pdfPicture(file).catch(() => null) : null;
    if (page !== null) {
        const img = el("img", { className: "pub-doc-img" });
        img.alt = "Diplôme à vérifier (PDF)";
        img.src = page;
        box.append(img);
    } else if (type === "application/pdf") {
        box.classList.add("pdf");
        box.append(icon("file-type-pdf"), el("span", { text: "Document PDF" }));
    } else {
        try {
            const img = el("img", { className: "pub-doc-img" });
            img.alt = "Document à vérifier";
            img.src = await dataUrl(file);
            box.append(img);
        } catch {
            box.classList.add("pdf");
            box.append(icon("photo"), el("span", { text: "Image" }));
        }
    }
    return box;
}

function caption(file) {
    const name = file.name && file.name.length <= 80 ? file.name : "document";
    const size = file.size >= 1024 * 1024
        ? (file.size / (1024 * 1024)).toFixed(1).replace(".", ",") + " Mo"
        : Math.max(1, Math.round(file.size / 1024)) + " Ko";
    return name + " · " + size;
}

// ------------------------------------------------------------------ verification

function animateSteps() {
    const steps = [...$("pub-steps").children];
    const bar = $("pub-bar");
    const timers = [];
    const mark = (index) => steps.forEach((step, i) => {
        step.className = i < index ? "done" : i === index ? "now" : "todo";
        step.replaceChildren(
            i < index ? icon("circle-check") : i === index ? el("span", { className: "pub-spin" }) : icon("clock"),
            el("span", { text: step.dataset.label }));
    });
    steps.forEach((step) => {
        step.dataset.label ??= step.textContent.trim();
    });
    mark(0);
    bar.style.width = "12%";
    timers.push(setTimeout(() => { mark(1); bar.style.width = "48%"; }, 500));
    timers.push(setTimeout(() => { mark(2); bar.style.width = "78%"; }, 1800));
    return () => {
        timers.forEach(clearTimeout);
        mark(3);
        bar.style.width = "100%";
    };
}

async function verify(file, type) {
    busy = true;
    const frame = await preview(file, type);
    $("pub-analyse-doc").replaceChildren(el("div", { className: "pub-scan" }, frame),
        el("p", { className: "pub-cap", text: caption(file) }));
    show("analyse");
    const finish = animateSteps();
    const started = Date.now();

    const form = new FormData();
    form.append("file", new File([file], type === "application/pdf" ? "document.pdf" : "document", { type }));
    const answer = await api("/verify", { method: "POST", body: form, auth: false, timeout: VERIFY_TIMEOUT_MS });

    await new Promise((resolve) => setTimeout(resolve, Math.max(0, MIN_ANALYSIS_MS - (Date.now() - started))));
    finish();
    busy = false;

    if (!answer.ok) {
        backHome();
        say(notice, failure(answer), "error");
        return;
    }
    const verdict = readVerdict(answer.data);
    const done = await preview(file, type);
    render(verdict, done, type === "application/pdf");
}

function failure(answer) {
    if (answer.status === 400 || answer.status === 415) {
        return "Ce fichier n'a pas pu être lu. Choisissez une photo, un scan ou le PDF du diplôme.";
    }
    if (answer.status === 413) {
        return "Fichier trop lourd (10 Mo au maximum). Reprenez la photo en qualité standard.";
    }
    if (answer.status === 429) {
        return "Trop de vérifications en peu de temps. Réessayez dans quelques minutes.";
    }
    if (answer.status === 503) {
        const wait = answer.retryAfter > 0 ? " (environ " + Math.min(answer.retryAfter, 120) + " s)" : "";
        return "Le service est très sollicité. Réessayez dans un instant" + wait + ".";
    }
    return answer.status === 0 ? MESSAGES.network : MESSAGES.server;
}

// ------------------------------------------------------------------ reading the server's answer

function text(value, max) {
    return typeof value === "string" && value.trim() !== "" && value.length <= max ? value.trim() : null;
}

function date(value) {
    if (typeof value !== "string" || value.length > 40) {
        return null;
    }
    const parsed = new Date(value);
    return Number.isNaN(parsed.getTime()) ? null : parsed;
}

function readDiploma(raw) {
    if (raw === null || typeof raw !== "object") {
        return null;
    }
    const institution = text(raw.institution, 200);
    const title = text(raw.title, 200);
    const year = Number.isInteger(raw.year) && raw.year >= 1950 && raw.year <= 2100 ? raw.year : null;
    return institution && title ? { institution, title, year } : null;
}

/** The verdict, or UNDETERMINED for anything unexpected: never a false "authentique". */
function readVerdict(data) {
    const verdict = data && VERDICTS.has(data.verdict) ? data.verdict : "UNDETERMINED";
    if (verdict === "AUTHENTIC" || verdict === "REVOKED") {
        const diploma = readDiploma(data.diploma);
        if (diploma === null) {
            return { verdict: "UNDETERMINED" };
        }
        return { verdict, diploma, revokedAt: verdict === "REVOKED" ? date(data.revokedAt) : null };
    }
    return { verdict };
}

// ------------------------------------------------------------------ the verdict

function band(kind, iconName, title, subtitle) {
    return el("div", { className: "pub-band " + kind },
        el("span", { className: "pub-seal" }, icon(iconName)),
        el("div", {}, el("h1", { text: title }), el("p", { text: subtitle })));
}

function facts(diploma, extra = []) {
    const list = el("dl", { className: "pub-facts" });
    const rows = [["Établissement", diploma.institution], ["Diplôme", diploma.title]];
    if (diploma.year !== null) {
        rows.push(["Année", String(diploma.year)]);
    }
    for (const [label, value] of [...rows, ...extra]) {
        list.append(el("dt", { text: label }), value instanceof Node ? el("dd", {}, value) : el("dd", { text: value }));
    }
    return list;
}

function points(kind, items) {
    return el("ul", { className: "pub-points " + kind },
        ...items.map(([iconName, label]) => el("li", {}, icon(iconName), el("span", { text: label }))));
}

function pill(kind, iconName, label) {
    return el("span", { className: "pub-pill " + kind }, icon(iconName), document.createTextNode(label));
}

function button(label, iconName, onClick, primary = true) {
    const node = withIcon(el("button", { type: "button", className: primary ? "pub-btn" : "pub-btn alt", text: label }), iconName);
    node.addEventListener("click", onClick);
    return node;
}

function again(label = "Vérifier un autre diplôme") {
    return button(label, "refresh", () => {
        qrRecord = null;
        history.replaceState(null, "", "/");
        backHome();
    });
}

function retake() {
    return button(lastPick === "camera" ? "Reprendre la photo" : "Choisir un autre fichier",
        lastPick === "camera" ? "camera" : "upload", () => { backHome(); pick(lastPick); });
}

function render({ verdict, diploma, revokedAt }, frame, pdf) {
    const stamp = "Vérifié le " + STAMP.format(new Date());
    const doc = el("div", { className: "pub-doc" }, frame);
    const panel = el("div", { className: "pub-panel" });
    let head;

    if (verdict === "AUTHENTIC") {
        head = band("ok", "shield-check", "Diplôme authentique", stamp);
        doc.append(pill("ok tag", "circle-check", "Sceau reconnu"));
        panel.append(
            el("h2", { text: "Délivré par" }),
            facts(diploma, [["État", pill("ok", "circle-check", "Valide")]]),
            el("h2", { text: "Ce que cela garantit" }),
            points("ok", [["check", "Le document provient bien de cet établissement"],
                ["check", "Le sceau de l'établissement est intact"],
                ["check", "Le diplôme n'a pas été retiré à ce jour"]]),
            el("p", { className: "pub-small", text: "Comparez le nom imprimé avec la pièce d'identité du candidat." }),
            el("div", { className: "pub-actions" }, again(),
                button("Imprimer ce résultat", "printer", () => window.print(), false)));
    } else if (verdict === "REVOKED") {
        head = band("rev", "ban", "Diplôme retiré", stamp);
        doc.append(pill("rev tag", "ban", "Retiré par l'établissement"));
        const since = revokedAt !== null ? [["Retiré le", DATE.format(revokedAt)]] : [];
        panel.append(
            el("h2", { text: "Délivré par" }),
            facts(diploma, [...since, ["État", pill("rev", "ban", "Retiré")]]),
            el("h2", { text: "Ce que cela signifie" }),
            points("rev", [["ban", "Ce diplôme n'est plus valable : l'établissement l'a retiré"],
                ["mail-forward", "Pour en connaître la raison, contactez l'établissement"]]),
            el("div", { className: "pub-actions" }, again(),
                button("Imprimer ce résultat", "printer", () => window.print(), false)));
    } else if (verdict === "FORGED") {
        head = band("ko", "alert-triangle", "Document falsifié", stamp);
        frame.classList.add("dim");
        doc.append(pill("ko tag", "x", "Sceau non conforme"));
        panel.append(
            el("h2", { text: "Ce que nous avons constaté" }),
            points("ko", [["x", "Le contenu ne correspond pas au sceau de l'établissement : il a été modifié après sa délivrance"]]),
            el("h2", { text: "Que faire" }),
            points("todo", [["ban", "Ne prenez aucune décision sur la base de ce document"],
                ["mail-forward", "Demandez l'original au candidat, ou contactez l'établissement"],
                ["photo", "Un doute sur la photo ? Vérifiez à nouveau avec le PDF reçu"]]),
            el("div", { className: "pub-actions" }, again()));
    } else if (pdf) {
        // A PDF has no lighting or framing to fix: it is not the one the institution sent.
        head = null;
        doc.append(pill("und tag", "eye", "Aucun sceau lisible dans ce PDF"));
        views.result.replaceChildren(el("div", { className: "pub-und" }, doc,
            el("h1", { text: "Ce PDF n'a pas pu être vérifié" }),
            el("p", { className: "pub-lead" }, document.createTextNode(
                "Ce fichier ne porte pas de sceau lisible : ce n'est pas le PDF délivré par l'établissement, "
                + "ou il a été réenregistré par un autre logiciel. "),
                el("b", { text: "Cela ne prouve pas une fraude." })),
            el("ul", { className: "pub-advice" },
                advice("file-type-pdf", "Demandez le PDF d'origine", "celui reçu de l'établissement, tel quel"),
                advice("camera", "Ou photographiez le diplôme papier", "à plat, bien éclairé, les 4 coins visibles"),
                advice("mail-forward", "Un doute persiste ?", "contactez l'établissement qui l'a délivré")),
            el("div", { className: "pub-dock" }, retake(),
                button("Prendre une photo", "camera", () => { backHome(); pick("camera"); }, false))));
    } else {
        head = null;
        frame.classList.add("blur");
        doc.append(pill("und tag", "eye", "Sceau illisible sur cette image"));
        views.result.replaceChildren(el("div", { className: "pub-und" }, doc,
            el("h1", { text: "Reprenons la photo" }),
            el("p", { className: "pub-lead" }, document.createTextNode("Nous n'avons pas pu lire votre image. "),
                el("b", { text: "Ce n'est pas un signe de fraude." })),
            el("ul", { className: "pub-advice" },
                advice("focus-2", "Posez le diplôme à plat", "téléphone bien parallèle, de face"),
                advice("sun", "Lumière du jour, sans flash", "évitez les reflets et les ombres"),
                advice("scan", "Les 4 coins visibles", "le document remplit l'écran")),
            el("div", { className: "pub-dock" }, retake(),
                button("J'ai le PDF, le déposer", "upload", () => { backHome(); pick("file"); }, false))));
    }
    if (head !== null) {
        views.result.replaceChildren(head, el("div", { className: "pub-grid" }, doc, panel));
    }
    show("result");
    views.result.focus();
}

function advice(iconName, title, detail) {
    return el("li", {}, el("span", { className: "pub-advice-icon" }, icon(iconName)),
        el("span", {}, el("b", { text: title }), el("small", { text: detail })));
}

// ------------------------------------------------------------------ the QR page: /d/{id}

async function openQr(id) {
    views.home.hidden = true;
    views.qr.hidden = false;
    views.qr.replaceChildren(el("p", { className: "pub-small", text: "Recherche du diplôme…" }));
    const answer = await api("/registry/" + encodeURIComponent(id), { auth: false });
    if (answer.status === 404) {
        views.qr.replaceChildren(
            el("p", { className: "pub-reg ko" }, icon("alert-triangle"), document.createTextNode("Code inconnu")),
            el("h1", { text: "Aucun diplôme enregistré" }),
            el("p", { className: "pub-lead", text: "Ce code ne correspond à aucun diplôme délivré avec EburSeal. "
                + "Le document qui le porte n'est pas fiable." }),
            el("div", { className: "pub-step" },
                el("p", { text: "Vous pouvez tout de même vérifier le document lui-même :" }),
                stepButtons()));
        return;
    }
    const record = answer.ok ? readRecord(answer.data) : null;
    if (record === null) {
        views.qr.replaceChildren(
            el("h1", { text: "Vérifiez le document" }),
            el("p", { className: "pub-lead", text: answer.status === 429
                ? "Trop de consultations en peu de temps. Vous pouvez vérifier le document directement :"
                : "La fiche du diplôme est indisponible pour le moment. Vous pouvez vérifier le document directement :" }),
            stepButtons());
        return;
    }
    qrRecord = record;
    const valid = record.state === "VALID";
    const children = [
        el("p", { className: "pub-reg" }, icon("file-certificate"), document.createTextNode("Diplôme enregistré")),
        el("h1", { text: record.title }),
        el("p", { className: "pub-inst", text: record.year !== null ? record.institution + " · " + record.year : record.institution }),
        valid ? pill("ok", "circle-check", "Valide") : pill("rev", "ban", "Retiré par l'établissement")
    ];
    if (valid) {
        children.push(el("div", { className: "pub-step" },
            el("b", { text: "Étape 2, indispensable" }),
            el("p", { text: "Un QR code peut être recopié sur un faux. Prenez le document en photo "
                + "pour confirmer qu'il n'a pas été modifié." }),
            stepButtons()));
    } else {
        children.push(el("div", { className: "pub-step" },
            el("p", { text: "Ce diplôme n'est plus valable. Pour en connaître la raison, contactez l'établissement." }),
            again("Vérifier un autre diplôme")));
    }
    views.qr.replaceChildren(...children);
}

function stepButtons() {
    return el("div", { className: "pub-step-actions" },
        button("Photographier le diplôme", "camera", () => pick("camera")),
        button("Déposer le PDF", "upload", () => pick("file"), false));
}

function readRecord(data) {
    const diploma = readDiploma(data);
    if (diploma === null || (data.state !== "VALID" && data.state !== "REVOKED")) {
        return null;
    }
    return { ...diploma, state: data.state };
}

// ------------------------------------------------------------------ start

function start() {
    document.querySelectorAll(".pub-choice").forEach((node) => {
        node.prepend(icon(node.dataset.pick === "camera" ? "camera" : "upload"));
        node.addEventListener("click", () => pick(node.dataset.pick));
    });
    document.querySelectorAll(".pub-tips li").forEach((node) => node.prepend(icon("check")));
    document.querySelectorAll("[data-icon]").forEach((node) => node.prepend(icon(node.dataset.icon)));
    withIcon($("staff-link"), "building");

    for (const [kind, input] of Object.entries(pickers)) {
        input.addEventListener("change", () => {
            lastPick = kind;
            accept(input.files[0]);
        });
    }
    // Drag and drop anywhere on the home page; the browser never opens the dropped file itself.
    const drop = $("pub-drop");
    window.addEventListener("dragover", (event) => {
        event.preventDefault();
        drop.classList.add("over");
    });
    window.addEventListener("dragleave", (event) => {
        if (event.relatedTarget === null) {
            drop.classList.remove("over");
        }
    });
    window.addEventListener("drop", (event) => {
        event.preventDefault();
        drop.classList.remove("over");
        lastPick = "file";
        accept(event.dataTransfer.files[0]);
    });

    const match = QR_PATH.exec(location.pathname);
    if (match) {
        openQr(match[1].toLowerCase());
    } else {
        if (location.pathname !== "/" && location.pathname !== "/index.html") {
            history.replaceState(null, "", "/");
        }
        show("home");
    }
}

start();
