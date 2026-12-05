package tn.supcom.eburseal.commun;

/** Registry status of a diploma (task 11). Never throws for an unknown id: UNKNOWN. */
public interface RevocationLookup {

    DiplomaStatus statusOf(String diplomaId);
}
