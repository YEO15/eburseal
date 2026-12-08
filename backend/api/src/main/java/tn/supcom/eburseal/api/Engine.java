package tn.supcom.eburseal.api;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tn.supcom.eburseal.keys.KeyVault;
import tn.supcom.eburseal.moteur.DctEngine;
import tn.supcom.eburseal.moteur.DissimulationEngine;

import java.security.SecureRandom;

/**
 * The dissimulation engine of the platform (tasks 9 and 10), built once from the platform keys
 * of the vault (placement, seal encryption). Stateless and thread-safe (Step 0 contract): one
 * instance serves every request.
 */
@ApplicationScoped
public class Engine {

    @Inject
    KeyVault vault;

    private DissimulationEngine engine;

    @PostConstruct
    void init() {
        engine = new DctEngine(vault.platform(), new SecureRandom());
    }

    public DissimulationEngine get() {
        return engine;
    }
}