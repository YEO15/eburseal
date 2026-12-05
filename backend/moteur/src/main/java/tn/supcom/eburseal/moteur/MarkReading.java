package tn.supcom.eburseal.moteur;

/** What the engine could read of one mark (watermark or fingerprint). */
public enum MarkReading {

    /** Detected with the expected key. */
    PRESENT,

    /** The picture is readable but the mark is not there (or made with another key). */
    ABSENT,

    /** The picture is too damaged to conclude. */
    UNREADABLE
}
