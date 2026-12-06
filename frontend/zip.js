/*
 * Task 21: ZIP in the browser, without any library (CSP: no external code).
 *  - reading: the entries of an .xlsx (a ZIP of XML files), inflated with the browser's own
 *    DecompressionStream; sizes are bounded before anything is decompressed (no zip bomb);
 *  - writing: the archive of the sealed diplomas, "stored" (PDF are already compressed), built
 *    from Blob parts so that hundreds of diplomas do not have to sit in one array in memory.
 */

const MAX_ENTRY_BYTES = 20 * 1024 * 1024;     // an XML sheet of a promotion is far below
const MAX_ENTRIES = 2000;

// ------------------------------------------------------------------ CRC-32 (ZIP)

const TABLE = new Uint32Array(256).map((_, n) => {
    let c = n;
    for (let k = 0; k < 8; k++) {
        c = c & 1 ? 0xEDB88320 ^ (c >>> 1) : c >>> 1;
    }
    return c >>> 0;
});

export function crc32(bytes, crc = 0) {
    let c = ~crc >>> 0;
    for (let i = 0; i < bytes.length; i++) {
        c = TABLE[(c ^ bytes[i]) & 0xFF] ^ (c >>> 8);
    }
    return ~c >>> 0;
}

// ------------------------------------------------------------------ reading

/** The entries of a ZIP: { name -> async () => Uint8Array }. Throws on anything unexpected. */
export function readZip(buffer) {
    const bytes = new Uint8Array(buffer);
    const view = new DataView(buffer);
    // End of central directory: last 22 bytes, or before a comment of at most 65535 bytes.
    let eocd = -1;
    for (let i = bytes.length - 22; i >= Math.max(0, bytes.length - 22 - 65535); i--) {
        if (view.getUint32(i, true) === 0x06054B50) {
            eocd = i;
            break;
        }
    }
    if (eocd < 0) {
        throw new Error("not a zip");
    }
    const count = view.getUint16(eocd + 10, true);
    let at = view.getUint32(eocd + 16, true);
    if (count > MAX_ENTRIES) {
        throw new Error("too many entries");
    }
    const entries = new Map();
    for (let n = 0; n < count; n++) {
        if (at + 46 > bytes.length || view.getUint32(at, true) !== 0x02014B50) {
            throw new Error("bad central directory");
        }
        const method = view.getUint16(at + 10, true);
        const compressed = view.getUint32(at + 20, true);
        const size = view.getUint32(at + 24, true);
        const nameLength = view.getUint16(at + 28, true);
        const extra = view.getUint16(at + 30, true);
        const comment = view.getUint16(at + 32, true);
        const local = view.getUint32(at + 42, true);
        const name = new TextDecoder().decode(bytes.subarray(at + 46, at + 46 + nameLength));
        at += 46 + nameLength + extra + comment;
        if (size > MAX_ENTRY_BYTES || compressed > MAX_ENTRY_BYTES || (method !== 0 && method !== 8)) {
            continue;                                // not needed, and never decompressed
        }
        entries.set(name, async () => {
            if (view.getUint32(local, true) !== 0x04034B50) {
                throw new Error("bad entry");
            }
            const start = local + 30 + view.getUint16(local + 26, true) + view.getUint16(local + 28, true);
            const data = bytes.subarray(start, start + compressed);
            const out = method === 0 ? data : await inflate(data, size);
            if (out.length !== size) {
                throw new Error("size mismatch");
            }
            return out;
        });
    }
    return entries;
}

async function inflate(data, expected) {
    const stream = new Blob([data]).stream().pipeThrough(new DecompressionStream("deflate-raw"));
    const reader = stream.getReader();
    const parts = [];
    let total = 0;
    for (;;) {
        const { done, value } = await reader.read();
        if (done) {
            break;
        }
        total += value.length;
        if (total > expected || total > MAX_ENTRY_BYTES) {
            await reader.cancel();
            throw new Error("entry larger than announced");
        }
        parts.push(value);
    }
    const out = new Uint8Array(total);
    let offset = 0;
    for (const part of parts) {
        out.set(part, offset);
        offset += part.length;
    }
    return out;
}

// ------------------------------------------------------------------ writing

/** Builds a ZIP of { name, blob } (stored, not compressed). Names are already safe (ASCII). */
export class ZipWriter {
    constructor() {
        this.parts = [];
        this.central = [];
        this.offset = 0;
    }

    async add(name, blob) {
        const nameBytes = new TextEncoder().encode(name);
        const crc = await blobCrc(blob);
        const header = new Uint8Array(30 + nameBytes.length);
        const h = new DataView(header.buffer);
        h.setUint32(0, 0x04034B50, true);
        h.setUint16(4, 20, true);                    // version needed
        h.setUint16(6, 0x0800, true);                // UTF-8 names
        h.setUint16(8, 0, true);                     // stored
        h.setUint32(14, crc, true);
        h.setUint32(18, blob.size, true);
        h.setUint32(22, blob.size, true);
        h.setUint16(26, nameBytes.length, true);
        header.set(nameBytes, 30);
        const entry = new Uint8Array(46 + nameBytes.length);
        const c = new DataView(entry.buffer);
        c.setUint32(0, 0x02014B50, true);
        c.setUint16(4, 20, true);
        c.setUint16(6, 20, true);
        c.setUint16(8, 0x0800, true);
        c.setUint32(16, crc, true);
        c.setUint32(20, blob.size, true);
        c.setUint32(24, blob.size, true);
        c.setUint16(28, nameBytes.length, true);
        c.setUint32(42, this.offset, true);
        entry.set(nameBytes, 46);
        this.parts.push(header, blob);
        this.central.push(entry);
        this.offset += header.length + blob.size;
    }

    get count() {
        return this.central.length;
    }

    finish() {
        const size = this.central.reduce((n, e) => n + e.length, 0);
        const end = new Uint8Array(22);
        const e = new DataView(end.buffer);
        e.setUint32(0, 0x06054B50, true);
        e.setUint16(8, this.central.length, true);
        e.setUint16(10, this.central.length, true);
        e.setUint32(12, size, true);
        e.setUint32(16, this.offset, true);
        return new Blob([...this.parts, ...this.central, end], { type: "application/zip" });
    }
}

async function blobCrc(blob) {
    const reader = blob.stream().getReader();
    let crc = 0;
    for (;;) {
        const { done, value } = await reader.read();
        if (done) {
            return crc;
        }
        crc = crc32(value, crc);
    }
}
