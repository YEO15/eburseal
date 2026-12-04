package tn.supcom.eburseal.commun.keys;

import java.util.Optional;

/** Finds the verification keys of a kid read from a seal. */
public interface KeyLookup {

    /** Empty for an unknown or malformed kid: the verdict is then UNDETERMINED, never AUTHENTIC. */
    Optional<VerificationKeys> byKid(String kid);
}
