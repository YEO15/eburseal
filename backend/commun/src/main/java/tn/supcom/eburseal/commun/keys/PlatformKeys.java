package tn.supcom.eburseal.commun.keys;

/**
 * Platform-wide secret keys (see {@link PlatformPurpose}). Given to the engine once, at
 * construction; never sent to a client.
 */
public interface PlatformKeys {

    /** Secret key of {@code length} bytes (16 to 64) for this purpose only; wiped by the caller. */
    byte[] derive(PlatformPurpose purpose, int length);
}
