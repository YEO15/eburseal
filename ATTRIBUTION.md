# 📑 Fiche d'Attribution, d'Intégrité Académique et d'Usage de l'IA

Ce document doit être obligatoirement complété, signé numériquement par chaque membre de l'équipe, et maintenu à jour à la racine du dépôt GitHub à chaque jalon.

> **Jalons couverts :** Phase 1 — Spécification & conception (tags `v0.2-ch2`, `v0.2.1-ch2`) ; Phase 2 — Conception sécurisée (cahier conceptuel v1.0), mise à jour du 15/11/2026 ; Sprint de rattrapage du 27–28/11/2026 — B1 (flux émission → vérification), F1 (suppression de Node.js), C2 (erreurs génériques), A2 (authentification), mise à jour du 28/11/2026 ; B2 (persistance PostgreSQL, anti-IDOR), C2 global (gestion d'erreurs), A3 (coffre de secrets), mise à jour du 29/11/2026.

---

## 👥 1. Identification de l'Équipe & Rôles

* **Établissement :** École Supérieure des Communications de Tunis (SUP'COM)
* **Année universitaire :** 2026–2027
* **Groupe / Trinôme ou Binôme N° :** Binôme 9
* **Nom de l'Application Métier :** EburSeal

### Membres de l'équipe :
1. **OUATTARA Yacouba** - Email : `yacouba.outtara@supcom.tn` - Rôle principal : Conception métier (sujet EburSeal), spécification SRE (cahier des charges, recueil des besoins, référentiel des exigences), squelette applicatif et CI initiale
2. **YEO Tanna Daouda** - Email : `tanna.yeo@supcom.tn` - Rôle principal : Revue croisée et assurance qualité, gestion du dépôt GitHub, CI/CD SecDevOps et configuration de sécurité du dépôt

---

## 📜 2. Déclaration d'Intégrité et d'Anti-Plagiat

Par la présente, nous certifions sur l'honneur que :
* L'architecture, la conception logicielle et l'implémentation métier de cette application sont le fruit de notre propre travail d'équipe.
* Aucun copier-coller de code, de diagrammes ou de documentations provenant d'un autre groupe de l'atelier n'a été effectué.
* Toute source externe (bibliothèques open-source, articles de recherche, documentation WildFly/Jakarta EE) a été correctement citée dans la documentation technique.

---

## 🤖 3. Déclaration de l'Usage des Intelligences Artificielles (IA)

Conformément aux directives de l'atelier, l'usage de l'IA (ChatGPT, Claude, GitHub Copilot, etc.) est autorisé exclusivement comme **assistant à la réflexion, à la structuration ou au débogage**, et non comme substitut à la production intellectuelle.

### 📊 Tableau de transparence IA (À compléter obligatoirement)

| Composant / Phase | IA utilisée (Nom/Version) | Pourcentage estimé de contenu généré | Rôle précis de l'IA & Prompts clés utilisés |
| :--- | :--- | :--- | :--- |
| **Choix et cadrage du sujet** (Y. Ouattara) | Claude Opus 5.5 (Anthropic) | ~5 % | L'idée (lutte contre la falsification des diplômes en Côte d'Ivoire) vient de l'équipe ; l'IA a aidé à faire ressortir le fingerprinting. Prompt : *« Comment mon sujet pourrait-il faire ressortir l'aspect Fingerprinting ? »* (→ un code aléatoire différent pour chaque copie et chaque destinataire). |
| **Phase 1 : Exigences (SRE)** (Y. Ouattara) | Claude Opus 5.5 (Anthropic) | ~30 % | Aide au choix de la méthodologie et brainstorming des exigences. Prompts : *« Sur quels critères doit-on se baser pour choisir une bonne méthodologie »* ; *« Quelles exigences peut-on avoir, faisons un brainstorming »*. |
| **Phase 1 : Modélisation initiale des menaces** (cas d'abus, récits d'abus, STRIDE, arbres d'attaque — intégrés au recueil) (Y. Ouattara) | Claude Opus 5.5 (Anthropic) | ~40 % | L'équipe a orienté les scénarios vers les fraudes réelles (faux complet, retouche, usurpation) et vérifié leur cohérence. Prompts : *« À partir de ces fraudes réelles, comment déterminer les cas d'abus et les récits d'abus ? »* ; *« C'est quoi le threat modelling de façon simple »* ; *« En considérant les attaques ? Justifie tes propositions. »* |
| **Cahier des charges** (Y. Ouattara) | Claude Opus 5.5 (Anthropic) | ~60 % | Rédaction et mise en page (génération PDF via Python/ReportLab). |
| **Squelette backend / frontend / CI** (Y. Ouattara) | Claude Opus 5.5 (Anthropic) | ~60 % | Explication de la CI GitHub Actions et des modèles d'issues, puis génération du squelette Jakarta EE 11, du test SR-AUZ-01, de la PWA minimale, de la CI et des modèles d'issues. Prompts : *« C'est quoi la CI GitHub Actions et des modèles d'issues ? Comment les implémenter ? »* |
| **Revue croisée et corrections de la spécification** (T. D. Yeo) | Claude Opus 5.5 (Anthropic) | ~75 % | Relecture critique du dépôt ; vérification d'un fait cité (affaire des douanes, par recherche web) ; rédaction des 6 corrections (SR-DIM-04/ENF-04 resynchronisation, SR-INT-02 isolation PDFBox, encadré « pourquoi c'est de la stéganographie », sources, schéma d'architecture). Décision de retenir EburSeal et validation des corrections par l'équipe. Une proposition alternative générée par l'IA (« TraceMark ») a été **abandonnée** au profit d'EburSeal. Prompts : *« Yacouba m'a envoyé une proposition »* (avec son dépôt) ; *« Tu dois me dire quoi lui expliquer concrètement pour le convaincre »* ; *« L'objectif est que je comprenne le projet dans les moindres détails, ce qui est demandé, ce que j'ai fait jusqu'à présent, comment et pourquoi, car je dois pouvoir l'expliquer de A à Z sans ambiguïté »*. |
| **CI/CD et sécurité du dépôt** (T. D. Yeo) | Claude Opus 5.5 (Anthropic) | ~60 % | Ajout du job OWASP Dependency-Check ; diagnostic des échecs CI à partir des journaux (faille haute Vite → 6.4.5, permission `pull-requests: read` pour gitleaks, clé NVD en secret) ; choix des protections GitHub (protection de `main`, Dependabot, CodeQL, push protection, signalement privé des failles). Modifications appliquées et poussées par T. D. Yeo. Prompts : journaux d'erreur de la CI collés tels quels pour diagnostic ; *« Je ne comprends pas : comment j'ouvre `.github/workflows/ci.yml` ? »* ; *« Il y a beaucoup d'options, dis-moi ce que je fais »*. |
| **Mise en page des documents** (T. D. Yeo) | Claude Opus 5.5 (Anthropic) | ~80 % | Réécriture du module `docs/src/vmpdf.py` d'après le modèle de rapport SUP'COM fourni par l'équipe (page de garde, Times 12, palette sobre) ; diagrammes en niveaux de gris. Prompts : *« Est-ce possible que je t'envoie un modèle avec le logo de SUP'COM et aussi la police Times New Roman taille 12 ? »* ; *« Je veux des modèles comme ça, bien faits et bien organisés, et évite les couleurs bizarres »* (avec le rapport modèle en pièce jointe). |
| **Gestion Git/GitHub et mises à jour du 09/11** (T. D. Yeo) | Claude Opus 5.5 (Anthropic) | ~40 % | Accompagnement pas à pas (branches, pull requests, fusion, tag, incidents Git sous Windows). Corrections du 09/11 (dépôt public, `SECURITY.md`, CSV standard, `build.sh`) éditées à la main par T. D. Yeo sur indications de l'IA. Prompts : *« Allons étape par étape, du début à la fin, sinon je risque de me perdre »* ; *« En attendant, est-ce qu'il y a quelque chose à corriger ? »*. |
| **Phase 2 : Cahier conceptuel (modélisation des menaces)** (T. D. Yeo) | Claude Opus 5.5 (Anthropic) | ~85 % | Rédaction du cahier conceptuel à partir des données de la phase 1 (actifs, cas d'abus CA-01 à CA-11, exigences SR-xx) : DFD et frontières de confiance, 31 menaces STRIDE contextualisées (Java 25 / Jakarta EE 11 / WildFly 42, moteur DCT) avec références CAPEC/CWE, critique de DREAD, notation OWASP Risk Rating, contre-mesures natives / applicatives, patrons de conception, complément LINDDUN ; génération PDF (`docs/src/cco.py`, `cco_data.py`, `diagrams_cco.py`). L'équipe a fixé le périmètre et les exigences du cours. Relecture croisée humaine par O. Yacouba (`docs/revues/relecture_cahier_conceptuel.pdf`) : 8 failles et incohérences relevées, vérifiées puis corrigées en v1.1. Prompts :    demande de rédaction du cahier conceptuel à partir du support de la séance 2, du recueil des besoins et du retour de l'encadrant (documents joints) ; *« Qu'en est-il de l'AHP ? »* ; *« Voici le retour de Yacouba après sa lecture, qu'est-ce que tu en penses ? »* ; consignes de l'encadrant pour la séance 2 transmises telles quelles. |
| **B1 — Flux émission → vérification** (T. D. Yeo) | Claude Opus 5.5 (Anthropic) | ~85 % | L'IA a proposé la conception (payload signé défini à un seul endroit, séparation de domaine, `kid` lié à un seul établissement, verdict *fail-closed*) et rédigé le code et les tests, étape par étape, avec explication ligne par ligne. T. D. Yeo a créé chaque fichier, compilé, exécuté les 58 tests, commité et ouvert les PR #22 et #23. **Erreur de l'IA détectée par la revue d'O. Yacouba** : `@RolesAllowed` présenté à tort comme déjà appliqué par WildFly (corrigé dans #24). Prompts : *« Allons étape par étape »* ; *« Le prof dit qu'il n'a besoin que de ce qui est sur main : qu'est-ce qu'on a à faire concrètement cette fois ? »* |
| **F1 — Suppression de Node.js** (T. D. Yeo) | Claude Opus 5.5 (Anthropic) | ~90 % | Consigne de l'encadrant relayée par T. D. Yeo. Page HTML/CSS/JS (CSP stricte, `textContent` uniquement) et job CI sans Node rédigés par l'IA, contrôles CI testés sur des cas valides et piégés. Décision de T. D. Yeo : l'ancien code en français reste en l'état et sera traduit en fin de projet (R1). Prompts : *« Rappel : le prof ne veut plus voir de Node.js, c'est une large surface d'attaque ; pour la suite, le code source doit être purement en anglais »* ; *« Ce qu'on a déjà fait, il faut le laisser d'abord ; quand on aura terminé, on viendra le modifier »*. |
| **C2 — Erreurs génériques (400 RFC 9457)** (T. D. Yeo) | Claude Opus 5.5 (Anthropic) | ~85 % | Faille trouvée par **O. Yacouba** (#24) : 500 avec détails internes. Correction (lecture stricte du JSON) et tests d'attaque rédigés par l'IA. **Un des tests a révélé un second trou** (texte accepté après l'objet JSON), corrigé dans la même PR. T. D. Yeo : exécution et lecture des résultats, PR #29. Prompts : le constat de Yacouba transmis tel quel, puis les sorties de test en échec collées pour diagnostic. |
| **Revue croisée A2 (#24, #25)** (T. D. Yeo) | Claude Opus 5.5 (Anthropic) | ~70 % | L'IA a analysé les 33 fichiers et expliqué chaque composant (Argon2id, PASETO v4, mécanisme Bearer). T. D. Yeo a vérifié l'ordre approbation → fusion dans l'historique et publié l'approbation avec 5 remarques non bloquantes (`LoginThrottle.clear()`, verrouillage de compte, `getRemoteAddr()`, droits du fichier de comptes, révocation des jetons). Prompt : *« Vérifie si Yacouba a fait ce qu'il devait faire »*. |
| **Contrôle de la mise en production** (T. D. Yeo) | Claude Opus 5.5 (Anthropic) | ~50 % | Rapport SSL Labs et DNS fournis par T. D. Yeo ; l'IA a relevé 3 points transmis à O. Yacouba (`preload` HSTS à retirer, renouvellement DNS-01 du certificat *wildcard*, adresse `iodef` personnelle). |
| **Contrôles d'intégration C2 et usurpation (#36)** (T. D. Yeo) | Claude Opus 5.5 (Anthropic) | ~85 % | Reprise des 2 suggestions faites par T. D. Yeo dans sa relecture de #31 ; tests rédigés par l'IA (compte `ci-esatic`, corps mal formés, `problem+json`), exécutés en CI sur un vrai WildFly. |
| **B2 — Persistance et anti-IDOR** (T. D. Yeo) | Claude Opus 5.5 (Anthropic) | ~85 % | L'IA a proposé le découpage (schéma inerte, puis code, puis infrastructure) et rédigé schéma, entité, règle d'accès, repository, endpoint et infrastructure CI (PostgreSQL, `datasource.cli`, mot de passe dans le coffre A3), étape par étape avec explication. T. D. Yeo a exécuté chaque étape et ouvert #40 (fermée, incluse dans #41) et #41. **Relecture d'O. Yacouba : 4 corrections justifiées** (trigger contre la « résurrection » d'un diplôme révoqué, panne BD masquée par un `catch` trop large, option inconnue acceptée par `secrets.sh`, mot de passe visible dans `ps`), appliquées dans `fe0627e`. **Erreur introduite pendant la correction** (définition de `die()` supprimée dans `secrets.sh`) non détectée par la vérification de l'IA, signalée par O. Yacouba. Prompts : *« Continuons avec B2 »* ; *« Travaillons, nous devons reprendre notre première position du classement »* ; *« Allons pas à pas »*. |
| **C2 global — Gestion d'erreurs** (T. D. Yeo) | Claude Opus 5.5 (Anthropic) | ~90 % | Tâche confiée par O. Yacouba dans sa répartition C1/C2 ; `ProblemDetails` et `GlobalExceptionMapper` rédigés par l'IA, avec tests unitaires et tests d'intégration (404, 405 + `Allow`, 415). T. D. Yeo : exécution, PR #43. Prompt : *« Est-ce possible de continuer à travailler sur la suite ? »* |
| **A2 — Authentification, TLS 1.3, mise en production** (O. Yacouba) | *À compléter par O. Yacouba* | *—* | *À compléter par O. Yacouba (rôle de l'IA et prompts clés).* |
| **Moteur de dissimulation** | — | 0 % | Non commencé (jalon J2). L'IA a seulement signalé une erreur de conception (LSB détruit par la compression JPEG → choix du domaine DCT). |

### 🛠️ Exemple de Prompt Clé (Le plus significatif utilisé par l'équipe) :
> *« Ceci est une idée que j'aimerais développer et déployer pour mon pays et je trouve pertinente et adéquate avec ce projet : concevoir une application permettant de lutter contre la falsification des diplômes en CI, un problème qui prend de plus en plus de l'ampleur. Alors, pourquoi serait-elle pertinente dans ce contexte ? »* — OUATTARA Yacouba

---

## ✍️ 4. Signatures des membres
En inscrivant votre nom ci-dessous dans le commit de validation, vous signez électroniquement ce document et vous engagez sur l'exactitude des informations fournies.

* **YEO Tanna Daouda** : Engagé / 09/11/2026 — phase 2 : Engagé / 15/11/2026 — sprint du 28/11 : Engagé / 28/11/2026 — sprint du 29/11 : Engagé / 29/11/2026
* **OUATTARA Yacouba** : Engagé / 10/11/2026 — phase 2 : Engagé / 15/11/2026 
