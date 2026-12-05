/*
 * Task 21: the institution's diploma template (API: /institution/template).
 * Its administrator uploads the blank diploma once, then drags each field to its place. The font,
 * sizes and colour are EburSeal's: what is shown here uses the same font as the server, and
 * "Exemple rempli" shows the page exactly as the server draws it.
 */
import { api, dataUrl, el, icon, say, withIcon } from "./api.js";
import { ask } from "./ui.js";

/** The fields, in the order of the list; size = share of the page height (as on the server). */
const FIELDS = [
    { key: "name", label: "Nom et prénoms", sample: "KONÉ Aminata Grâce", size: 0.031, locked: true },
    { key: "title", label: "Intitulé du diplôme", sample: "Master Cybersécurité", size: 0.024 },
    { key: "mention", label: "Mention", sample: "Mention Très bien", size: 0.018 },
    { key: "date", label: "Date de délivrance", sample: "", size: 0.0165 },
    { key: "holder", label: "Matricule", sample: "Matricule ETU-2026-0412", size: 0.0145 }
];
const MIN_X = 0.10;
const MAX_X = 0.90;
const MIN_Y = 0.04;
const MAX_Y = 0.96;
const SNAP = 0.02;
const MAX_BYTES = 10 * 1024 * 1024;
const DAY = new Intl.DateTimeFormat("fr-FR", { day: "numeric", month: "long", year: "numeric" });

const content = document.getElementById("tpl-content");
const fileInput = document.getElementById("tpl-file");
const replaceButton = withIcon(document.getElementById("tpl-replace"), "replace");
let notice = null;
let layout = null;          // { name: {x, y, shown}, ... }
let saved = "";             // the layout as last saved, to know if there are changes
let background = "";        // data: address of the empty template (small JPEG)
let paper = null;
let resizeWatch = null;
let onLayoutChange = () => {};

/** Called by staff.js each time the view is shown. */
export function showTemplate(noticeElement) {
    notice = noticeElement;
    load();
}

/** Called at logout: nothing of the previous session stays on screen. */
export function resetTemplate() {
    layout = null;
    saved = "";
    background = "";
    paper = null;
    if (resizeWatch) {
        resizeWatch.disconnect();
    }
    content.replaceChildren();
    replaceButton.hidden = true;
}

async function load() {
    const answer = await api("/institution/template");
    if (!answer.ok || !answer.data || typeof answer.data.configured !== "boolean") {
        if (answer.status !== 401) {
            say(notice, answer.message, "error");
        }
        return;
    }
    layout = structuredClone(answer.data.layout);
    saved = JSON.stringify(layout);
    if (!answer.data.configured) {
        replaceButton.hidden = true;
        content.replaceChildren(dropzone());
        return;
    }
    const image = await api("/institution/template/background", { as: "blob" });
    if (!image.ok || !image.data) {
        say(notice, image.message, "error");
        return;
    }
    background = await dataUrl(image.data);
    replaceButton.hidden = false;
    renderEditor();
}

// ------------------------------------------------------------------ upload

function dropzone() {
    const zone = el("div", { className: "dropzone", role: "button", tabindex: "0",
        "aria-label": "Déposer le modèle de diplôme" },
    el("span", { className: "empty-icon" }, icon("upload")),
    el("h3", { text: "Déposez votre modèle de diplôme" }),
    el("p", { text: "Votre diplôme vierge, sans nom d'étudiant, tel que vous l'imprimez. "
        + "PDF d'une page, PNG ou JPEG, 10 Mo au plus." }),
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
            upload(event.dataTransfer.files[0]);
        }
    });
    return zone;
}

fileInput.addEventListener("change", () => {
    if (fileInput.files.length > 0) {
        upload(fileInput.files[0]);
    }
    fileInput.value = "";
});

replaceButton.addEventListener("click", async () => {
    const confirmed = await ask({
        title: "Changer le fond du modèle ?",
        text: "Les champs gardent leur position. Les diplômes déjà émis ne changent pas.",
        confirm: "Choisir un fichier"
    });
    if (confirmed !== null) {
        fileInput.click();
    }
});

/** The real type, from the first bytes (as the server does): never the name or the browser's guess. */
async function kindOf(file) {
    const head = new Uint8Array(await file.slice(0, 8).arrayBuffer());
    const starts = (...bytes) => bytes.every((b, i) => head[i] === b);
    if (starts(0x25, 0x50, 0x44, 0x46)) {
        return "application/pdf";
    }
    if (starts(0x89, 0x50, 0x4E, 0x47)) {
        return "image/png";
    }
    if (starts(0xFF, 0xD8, 0xFF)) {
        return "image/jpeg";
    }
    return null;
}

async function upload(file) {
    const kind = await kindOf(file);
    if (kind === null) {
        say(notice, "Ce fichier n'est ni un PDF, ni une image PNG ou JPEG.", "error");
        return;
    }
    if (file.size > MAX_BYTES) {
        say(notice, "Ce fichier dépasse 10 Mo. Exportez-le en qualité standard et réessayez.", "error");
        return;
    }
    say(notice, "Envoi du modèle…", "info");
    const answer = await api("/institution/template/background", {
        method: "PUT", body: file, contentType: kind, timeout: 90000
    });
    if (answer.ok) {
        say(notice, "Modèle enregistré. Placez maintenant les informations.", "ok");
        load();
    } else if (answer.status === 400) {
        say(notice, "Ce fichier n'a pas pu être utilisé. Il doit avoir une seule page, sans mot de passe "
            + "ni contenu actif. Exportez-le à nouveau depuis votre logiciel et réessayez.", "error");
    } else if (answer.status !== 401) {
        say(notice, answer.message, "error");
    }
}

// ------------------------------------------------------------------ editor

function renderEditor() {
    const image = el("img", { "aria-label": "Votre modèle de diplôme" });
    image.alt = "Votre modèle de diplôme";
    image.src = background;
    paper = el("div", { className: "paper" }, image, el("span", { className: "guide" }));
    const chips = FIELDS.map((field) => chip(field));
    paper.append(...chips);

    const placeMode = el("button", { type: "button" }, icon("arrows-move"), "Placer les champs");
    const exampleMode = el("button", { type: "button" }, icon("eye"), "Exemple rempli");
    placeMode.setAttribute("aria-pressed", "true");
    exampleMode.setAttribute("aria-pressed", "false");
    const preview = el("img", { hidden: "" });
    preview.alt = "Exemple de diplôme rempli";
    const stage = el("div", {}, paper, preview);
    placeMode.addEventListener("click", () => {
        placeMode.setAttribute("aria-pressed", "true");
        exampleMode.setAttribute("aria-pressed", "false");
        paper.hidden = false;
        preview.hidden = true;
    });
    exampleMode.addEventListener("click", async () => {
        exampleMode.disabled = true;
        const answer = await api("/institution/template/preview", { method: "POST", as: "blob", json: {
            layout, text: { name: "KONÉ Aminata Grâce", title: "Master Cybersécurité", mention: "Très bien",
                issuedOn: new Date().toISOString().slice(0, 10), holderId: "ETU-2026-0412" }
        } });
        exampleMode.disabled = false;
        if (!answer.ok || !answer.data) {
            if (answer.status !== 401) {
                say(notice, answer.message, "error");
            }
            return;
        }
        preview.src = await dataUrl(answer.data);
        placeMode.setAttribute("aria-pressed", "false");
        exampleMode.setAttribute("aria-pressed", "true");
        paper.hidden = true;
        preview.hidden = false;
        preview.className = "paper";
    });

    const dirty = el("p", { className: "dirty", hidden: "" }, icon("alert-circle"), "Modifications non enregistrées");
    const save = el("button", { type: "button", className: "primary" }, icon("device-floppy"), "Enregistrer");
    save.addEventListener("click", async () => {
        save.disabled = true;
        const answer = await api("/institution/template/layout", { method: "PUT", json: layout });
        save.disabled = false;
        if (answer.ok) {
            saved = JSON.stringify(layout);
            changed();
            say(notice, "Modèle enregistré. Il servira pour les prochains diplômes émis.", "ok");
        } else if (answer.status !== 401) {
            say(notice, answer.message, "error");
        }
    });

    const rows = FIELDS.map((field) => row(field, chips));
    const panel = el("div", { className: "fields" },
        el("h3", { text: "Informations du diplôme" }),
        el("p", { text: "Glissez chaque information à sa place sur le modèle, ou sélectionnez-la puis "
            + "utilisez les flèches du clavier." }),
        ...rows,
        el("div", { className: "field-row auto" }, icon("qrcode"),
            el("span", { className: "grow", text: "QR de vérification" }),
            el("span", { className: "locked", text: "placé automatiquement" })),
        el("p", { className: "tip" }, icon("info-circle"),
            el("span", { text: "Chaque information se centre sur sa position. Un nom très long est réduit "
                + "automatiquement pour tenir sur la page." })),
        el("div", { className: "actions" }, save),
        dirty);

    content.replaceChildren(el("div", { className: "editor" },
        el("div", { className: "paper-wrap" }, el("div", { className: "seg", role: "group",
            "aria-label": "Affichage" }, placeMode, exampleMode), stage),
        panel));

    function changed() {
        dirty.hidden = JSON.stringify(layout) === saved;
    }
    onLayoutChange = changed;

    // Font sizes follow the displayed page, as they follow the real page on the server.
    if (resizeWatch) {
        resizeWatch.disconnect();
    }
    resizeWatch = new ResizeObserver(() => sizeChips(chips));
    resizeWatch.observe(paper);
    image.addEventListener("load", () => sizeChips(chips));
}

function sizeChips(chips) {
    const height = paper.getBoundingClientRect().height;
    chips.forEach((node, i) => {
        node.style.fontSize = Math.max(8, FIELDS[i].size * height) + "px";
    });
}

function sampleOf(field) {
    return field.key === "date" ? "Délivré le " + DAY.format(new Date()) : field.sample;
}

function chip(field) {
    const node = el("div", { className: "chip " + field.key, tabindex: "0", role: "button",
        "aria-label": field.label + " : glisser ou utiliser les flèches pour le déplacer" }, sampleOf(field));
    place(node, field.key);
    node.hidden = !layout[field.key].shown;

    node.addEventListener("pointerdown", (event) => {
        event.preventDefault();
        node.setPointerCapture(event.pointerId);
        node.classList.add("dragging");
        node.focus();
    });
    node.addEventListener("pointermove", (event) => {
        if (!node.hasPointerCapture(event.pointerId)) {
            return;
        }
        const box = paper.getBoundingClientRect();
        move(node, field.key, (event.clientX - box.left) / box.width, (event.clientY - box.top) / box.height);
    });
    const stop = (event) => {
        if (node.hasPointerCapture(event.pointerId)) {
            node.releasePointerCapture(event.pointerId);
        }
        node.classList.remove("dragging");
        paper.classList.remove("snapping");
    };
    node.addEventListener("pointerup", stop);
    node.addEventListener("pointercancel", stop);
    node.addEventListener("keydown", (event) => {
        const step = event.shiftKey ? 0.02 : 0.005;
        const moves = { ArrowLeft: [-step, 0], ArrowRight: [step, 0], ArrowUp: [0, -step], ArrowDown: [0, step] };
        if (moves[event.key]) {
            event.preventDefault();
            const at = layout[field.key];
            move(node, field.key, at.x + moves[event.key][0], at.y + moves[event.key][1], false);
        }
    });
    return node;
}

/** Moves a field: kept on the page, and drawn to the centre line when it comes close to it. */
function move(node, key, x, y, snap = true) {
    let nx = Math.min(MAX_X, Math.max(MIN_X, x));
    const ny = Math.min(MAX_Y, Math.max(MIN_Y, y));
    const snapping = snap && Math.abs(nx - 0.5) < SNAP;
    if (snapping) {
        nx = 0.5;
    }
    paper.classList.toggle("snapping", snapping);
    layout[key] = { x: Math.round(nx * 10000) / 10000, y: Math.round(ny * 10000) / 10000, shown: layout[key].shown };
    place(node, key);
    onLayoutChange();
}

function place(node, key) {
    node.style.left = (layout[key].x * 100) + "%";
    node.style.top = (layout[key].y * 100) + "%";
}

function row(field, chips) {
    const index = FIELDS.indexOf(field);
    const parts = [el("span", { className: "swatch" }), el("span", { className: "grow", text: field.label })];
    if (field.locked) {
        parts.push(el("span", { className: "locked", text: "toujours affiché" }));
    } else {
        const box = el("input", { type: "checkbox", "aria-label": "Afficher : " + field.label });
        box.checked = layout[field.key].shown;
        box.addEventListener("change", () => {
            layout[field.key] = { ...layout[field.key], shown: box.checked };
            chips[index].hidden = !box.checked;
            onLayoutChange();
        });
        parts.push(el("label", { className: "switch" }, box, el("span")));
    }
    return el("div", { className: "field-row" }, ...parts);
}
