/**
 * Task 27: bounded image work. Rasterizing a PDF and running the engine on a page are the most
 * expensive things a request can trigger (hundreds of MB and seconds of CPU for one page): an
 * attacker sending a few files at once must not exhaust the memory or the processors.
 *
 * <p>Every such job goes through {@link BoundedImaging#run}: at most N jobs at a time, a short
 * wait for a free slot (then 503 + Retry-After), a time limit per job (then a generic 400,
 * counted by the intrusion detection like any rejected input).
 */
package tn.supcom.eburseal.imaging;
