/*
 * SHA3-224 (FIPS 202) for the login page (task 18): the browser sends SHA3-224(password),
 * never the password itself; the server stores Argon2id of that value (iam module).
 *
 * Written here because the Web Crypto API has no SHA3 and the project uses no npm package
 * (no Node.js). Plain Keccak-f[1600] on 64-bit lanes held as BigInt: simple to review, fast
 * enough for one password. Checked against the FIPS 202 / NIST examples and against Java's
 * MessageDigest("SHA3-224") (frontend/sha3-check.html, run by the CI).
 *
 * The UTF-8 bytes of the password are hashed as typed, without Unicode normalization:
 * exactly what AccountTool does when it creates the account.
 */

const MASK = (1n << 64n) - 1n;
const RATE = 144;                 // bytes: 1600 - 2 * 224 bits = 1152 bits
const OUTPUT = 28;                // bytes: 224 bits

const ROUND_CONSTANTS = [
    0x0000000000000001n, 0x0000000000008082n, 0x800000000000808an, 0x8000000080008000n,
    0x000000000000808bn, 0x0000000080000001n, 0x8000000080008081n, 0x8000000000008009n,
    0x000000000000008an, 0x0000000000000088n, 0x0000000080008009n, 0x000000008000000an,
    0x000000008000808bn, 0x800000000000008bn, 0x8000000000008089n, 0x8000000000008003n,
    0x8000000000008002n, 0x8000000000000080n, 0x000000000000800an, 0x800000008000000an,
    0x8000000080008081n, 0x8000000000008080n, 0x0000000080000001n, 0x8000000080008008n
];
// Rotation offsets r[x + 5y] (FIPS 202, table 2).
const ROTATIONS = [
    0n, 1n, 62n, 28n, 27n,
    36n, 44n, 6n, 55n, 20n,
    3n, 10n, 43n, 25n, 39n,
    41n, 45n, 15n, 21n, 8n,
    18n, 2n, 61n, 56n, 14n
];

function rotl(value, shift) {
    return shift === 0n ? value : ((value << shift) | (value >> (64n - shift))) & MASK;
}

function keccakF(lanes) {
    const c = new Array(5);
    const b = new Array(25);
    for (let round = 0; round < 24; round++) {
        for (let x = 0; x < 5; x++) {                                    // theta
            c[x] = lanes[x] ^ lanes[x + 5] ^ lanes[x + 10] ^ lanes[x + 15] ^ lanes[x + 20];
        }
        for (let x = 0; x < 5; x++) {
            const d = c[(x + 4) % 5] ^ rotl(c[(x + 1) % 5], 1n);
            for (let y = 0; y < 25; y += 5) {
                lanes[x + y] ^= d;
            }
        }
        for (let x = 0; x < 5; x++) {                                    // rho and pi
            for (let y = 0; y < 5; y++) {
                b[y + 5 * ((2 * x + 3 * y) % 5)] = rotl(lanes[x + 5 * y], ROTATIONS[x + 5 * y]);
            }
        }
        for (let y = 0; y < 25; y += 5) {                                // chi
            for (let x = 0; x < 5; x++) {
                lanes[x + y] = b[x + y] ^ ((~b[(x + 1) % 5 + y] & MASK) & b[(x + 2) % 5 + y]);
            }
        }
        lanes[0] ^= ROUND_CONSTANTS[round];                              // iota
    }
}

/** SHA3-224 of bytes (Uint8Array), as a Uint8Array of 28 bytes. */
export function sha3_224(bytes) {
    // Padding "SHA3" (domain bits 01) + pad10*1: 0x06 ... 0x80, to a multiple of the rate.
    const length = Math.floor(bytes.length / RATE) * RATE + RATE;
    const padded = new Uint8Array(length);
    padded.set(bytes);
    padded[bytes.length] ^= 0x06;
    padded[length - 1] ^= 0x80;

    const lanes = new Array(25).fill(0n);
    for (let block = 0; block < length; block += RATE) {
        for (let i = 0; i < RATE / 8; i++) {                             // little-endian lanes
            let lane = 0n;
            for (let k = 7; k >= 0; k--) {
                lane = (lane << 8n) | BigInt(padded[block + 8 * i + k]);
            }
            lanes[i] ^= lane;
        }
        keccakF(lanes);
    }
    const out = new Uint8Array(OUTPUT);
    for (let i = 0; i < OUTPUT; i++) {
        out[i] = Number((lanes[i >> 3] >> BigInt(8 * (i & 7))) & 0xffn);
    }
    return out;
}

/** SHA3-224 of the UTF-8 encoding of text, as lowercase hex: what /auth/login expects. */
export function sha3_224Hex(text) {
    const digest = sha3_224(new TextEncoder().encode(text));
    return Array.from(digest, (byte) => byte.toString(16).padStart(2, "0")).join("");
}
