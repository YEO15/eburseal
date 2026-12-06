/*
 * Task 21: reads the list of graduates exported from a school's software, in the browser:
 * Excel (.xlsx) or CSV (comma, semicolon or tab; UTF-8, or the Windows encoding French Excel
 * uses). Returns { headers, rows } as plain text: nothing is interpreted as a formula or HTML.
 * The file never leaves the computer: only the lines are sent, one diploma at a time.
 */
import { readZip } from "./zip.js";

export const MAX_ROWS = 2000;
/** A list of graduates has a handful of columns; cells beyond this one are ignored. */
const MAX_COLUMNS = 64;
const MAX_FILE_BYTES = 5 * 1024 * 1024;

export async function readSheet(file) {
    if (file.size > MAX_FILE_BYTES) {
        throw new SheetError("Cette liste dépasse 5 Mo.");
    }
    const buffer = await file.arrayBuffer();
    const head = new Uint8Array(buffer, 0, Math.min(4, buffer.byteLength));
    const table = head[0] === 0x50 && head[1] === 0x4B ? await xlsx(buffer) : csv(decode(buffer));
    const rows = table.filter((row) => row.some((cell) => cell.trim() !== ""));
    if (rows.length < 2) {
        throw new SheetError("La liste est vide : il faut une ligne d'en-têtes puis une ligne par diplômé.");
    }
    if (rows.length - 1 > MAX_ROWS) {
        throw new SheetError("La liste dépasse " + MAX_ROWS + " diplômés : découpez-la en plusieurs fichiers.");
    }
    return { headers: rows[0].map((h) => h.trim()), rows: rows.slice(1) };
}

export class SheetError extends Error {
}

// ------------------------------------------------------------------ CSV

/** UTF-8 if valid (with or without BOM), else Windows-1252, as French Excel saves "CSV". */
function decode(buffer) {
    try {
        return new TextDecoder("utf-8", { fatal: true }).decode(buffer).replace(/^﻿/, "");
    } catch {
        return new TextDecoder("windows-1252").decode(buffer);
    }
}

function csv(text) {
    const firstLine = text.split(/\r?\n/, 1)[0];
    const separator = [";", "\t", ","].map((s) => [s, firstLine.split(s).length])
        .sort((a, b) => b[1] - a[1])[0][0];
    const rows = [];
    let row = [];
    let cell = "";
    let quoted = false;
    for (let i = 0; i < text.length; i++) {
        const c = text[i];
        if (quoted) {
            if (c === "\"" && text[i + 1] === "\"") {
                cell += "\"";
                i++;
            } else if (c === "\"") {
                quoted = false;
            } else {
                cell += c;
            }
        } else if (c === "\"" && cell === "") {
            quoted = true;
        } else if (c === separator) {
            row.push(cell);
            cell = "";
        } else if (c === "\n" || c === "\r") {
            if (c === "\r" && text[i + 1] === "\n") {
                i++;
            }
            row.push(cell);
            rows.push(row);
            row = [];
            cell = "";
            if (rows.length > MAX_ROWS + 1) {
                break;
            }
        } else {
            cell += c;
        }
    }
    if (cell !== "" || row.length > 0) {
        row.push(cell);
        rows.push(row);
    }
    return rows;
}

// ------------------------------------------------------------------ Excel

async function xlsx(buffer) {
    let entries;
    try {
        entries = readZip(buffer);
    } catch {
        throw new SheetError("Ce fichier Excel est illisible. Enregistrez-le à nouveau au format .xlsx.");
    }
    const text = async (name) => entries.has(name) ? new TextDecoder().decode(await entries.get(name)()) : null;
    const xml = (source) => source === null ? null : new DOMParser().parseFromString(source, "application/xml");

    const shared = [];
    const strings = xml(await text("xl/sharedStrings.xml"));
    if (strings) {
        for (const si of strings.getElementsByTagName("si")) {
            shared.push([...si.getElementsByTagName("t")].map((t) => t.textContent).join(""));
        }
    }
    const sheet = xml(await text(await firstSheet(text, xml)));
    if (!sheet || sheet.getElementsByTagName("parsererror").length > 0) {
        throw new SheetError("La première feuille de ce fichier Excel est illisible.");
    }
    const rows = [];
    for (const r of sheet.getElementsByTagName("row")) {
        const row = [];
        for (const c of r.getElementsByTagName("c")) {
            const column = columnIndex(c.getAttribute("r") || "");
            // A crafted cell such as r="ZZZZZZ1" would ask for an array of hundreds of millions of
            // entries and freeze the tab: such cells are skipped.
            if (column >= MAX_COLUMNS || (column < 0 && row.length >= MAX_COLUMNS)) {
                continue;
            }
            const type = c.getAttribute("t");
            const v = c.getElementsByTagName("v")[0];
            let value = "";
            if (type === "s" && v) {
                value = shared[Number(v.textContent)] ?? "";
            } else if (type === "inlineStr") {
                value = [...c.getElementsByTagName("t")].map((t) => t.textContent).join("");
            } else if (v) {
                value = v.textContent;           // numbers stay as written (no formula is run)
            }
            row[column >= 0 ? column : row.length] = value;
        }
        rows.push(Array.from(row, (cell) => cell ?? ""));
        if (rows.length > MAX_ROWS + 1) {
            break;
        }
    }
    return rows;
}

/** The first sheet of the workbook, as Excel orders them (workbook.xml + its relations). */
async function firstSheet(text, xml) {
    const workbook = xml(await text("xl/workbook.xml"));
    const relations = xml(await text("xl/_rels/workbook.xml.rels"));
    const first = workbook?.getElementsByTagName("sheet")[0];
    const id = first?.getAttribute("r:id") || first?.getAttributeNS(
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id");
    for (const rel of relations?.getElementsByTagName("Relationship") ?? []) {
        if (rel.getAttribute("Id") === id) {
            const target = rel.getAttribute("Target").replace(/^\/?(xl\/)?/, "");
            return "xl/" + target;
        }
    }
    return "xl/worksheets/sheet1.xml";
}

function columnIndex(reference) {
    const letters = /^[A-Z]+/.exec(reference);
    if (!letters) {
        return -1;
    }
    if (letters[0].length > 3) {                 // beyond XFD, the last column of Excel
        return Number.MAX_SAFE_INTEGER;
    }
    let n = 0;
    for (const ch of letters[0]) {
        n = n * 26 + (ch.charCodeAt(0) - 64);
    }
    return n - 1;
}
