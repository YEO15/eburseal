# EburSeal

**Le sceau invisible des diplômes ivoiriens** — plateforme web de délivrance et de vérification de diplômes infalsifiables.

> *Ebur* : « ivoire » en latin, racine d'« Éburnie », nom poétique de la Côte d'Ivoire. *Seal* : le sceau.

Projet de l'atelier *Sécurité Applicative* — SUP'COM, 3ᵉ année cycle ingénieur, option CySeD (2026-2027).
Binôme : **OUATTARA Yacouba** · **YEO Tanna Daouda** (responsabilités partagées, revue croisée obligatoire).
Encadrant : Dr. Ing. Mohamed-Becha Kaâniche.

> 🌐 Dépôt **public** (à la demande de l'encadrant, pour l'évaluation outillée). Tous droits réservés (voir [LICENSE](LICENSE)).

## Le problème

En Côte d'Ivoire, la fraude aux diplômes est récurrente (faux diplômes dans la fonction publique, les écoles de formation, les
concours). EburSeal permet à quiconque de savoir **en quelques secondes** si un diplôme est **authentique, intact et présenté
par son vrai titulaire**.

| Fraude | Technique de dissimulation | Ce qu'elle prouve |
|---|---|---|
| Faux complet | **Watermarking** — filigrane invisible lié à la clé de l'établissement | **Qui** a émis le diplôme |
| Diplôme retouché | **Stéganographie** — données officielles signées cachées dans le document | **Ce qui** a été émis |
| Diplôme usurpé | **Fingerprinting** — empreinte unique par copie partagée | **À qui** la copie a été remise |

## Documents (séance 2 — spécification & conception)

- 📄 [Cahier des charges](docs/cahier_des_charges.pdf)
- 📄 [Recueil des besoins fonctionnels et SRE](docs/recueil_des_besoins.pdf) — **SQUARE adapté** + cas d'abus, récits d'abus, arbres d'attaque, STRIDE, priorisation AHP
- 📊 [Référentiel des exigences de sécurité (CSV)](docs/exigences.csv)

## Documents (phase 2 — conception sécurisée)

- 📄 [Cahier conceptuel](docs/cahier_conceptuel.pdf) — DFD et frontières de confiance, **STRIDE par élément** (31 menaces contextualisées, CAPEC/CWE), critique de DREAD, notation **OWASP Risk Rating**, contre-mesures natives / applicatives, patrons de conception, complément LINDDUN

## Socle technique

| Couche | Technologie |
|---|---|
| Serveur | **Jakarta EE 11** sur **WildFly 42**, **Java 25** |
| Client | Page HTML/CSS/JS pure, **sans Node.js ni npm** (consigne de l'encadrant : surface d'attaque réduite), servie par WildFly avec une CSP stricte |
| Documents | Apache PDFBox (rastérisation), moteur DCT 8×8 (filigrane, sceau, empreinte) |
| Authentification | Argon2id (serveur) sur SHA3-224 (client), jetons **PASETO v4.public** de 15 min, `@RolesAllowed` appliqué |
| Secrets | Coffre Elytron (*credential store*) : clés de signature, clé d'audit, mot de passe du keystore et de la base stockés chiffrés (`${ENC::…}`), jamais en clair |
| Base de données | PostgreSQL 17 + JPA : schéma appliqué par le propriétaire et seulement **validé** par l'application ; compte applicatif à moindre privilège (pas de `DELETE`, pas de DDL) |
| Journalisation | Journal d'audit **chaîné HMAC-SHA256**, en ajout seul (triggers, même pour le propriétaire), `correlationId` par requête, hygiène des journaux (pas de secret, IP pseudonymisée) |
| Détection d'intrusion | Approche **OWASP AppSensor** : points de détection (force brute, IDOR, faux jetons, entrées malformées, leurres), réponse par blocage temporaire |
| Historique | **Hibernate Envers** : chaque version d'un diplôme, attribuée à l'auteur du jeton et reliée au journal d'audit par le `correlationId` ; tables en ajout seul |
| CI | GitHub Actions : build, tests, SCA, recherche de secrets, contrôles du front sans Node, CodeQL, **tests d'attaque sur un vrai WildFly + PostgreSQL** (intégration, audit, historique, détection d'intrusion) |

## Structure du dépôt

```
backend/     Projet Maven multi-modules : commun, crypto, moteur, banc, iam, api (WAR Jakarta EE 11, API REST sous /api)
frontend/    Page de vérification statique (index.html, style.css, verify.js), sans Node.js
deploy/      Scripts WildFly (jboss-cli) : hôtes, API, TLS 1.3, sécurité, secrets, base de données ;
             db/ (schema.sql, audit.sql, history.sql, setup-db.sh) ; tls/ (renouvellement du certificat) ;
             ci/ (tests d'intégration et d'attaque) ; deploy.sh (déploiement en une commande)
docs/        PDF remis + sources (docs/src) pour régénérer les documents
.github/     CI, modèles d'issues (feature, abuse-story, security-story), modèle de PR
```

## Démarrer

```bash
# Back-end (JDK 25 + Maven) → backend/api/target/api-1.0.war
mvn -f backend/pom.xml verify
cp backend/api/target/api-1.0.war $WILDFLY_HOME/standalone/deployments/
$WILDFLY_HOME/bin/standalone.sh
curl -k https://localhost:8443/api-1.0/api/info       # {"application":"EburSeal","status":"up"}

# Front-end : aucun build, ce sont des fichiers statiques.
# Copier le contenu de frontend/ dans le dossier servi par WildFly (propriété host.path de add-host.cli).
```

## État actuel (01/12/2026)

| Fonction | Endpoint | Accès | Statut |
|---|---|---|---|
| Vérifier un diplôme | `POST /api/verify` | Public | ✅ Signature Ed25519 sur JCS, verdict *fail-closed* (AUTHENTIC / FORGED / UNDETERMINED), réponse limitée au verdict ; un serveur mal configuré répond UNDETERMINED, jamais FORGED |
| Émettre un diplôme | `POST /api/diplomas` | ISSUER authentifié | ✅ L'établissement vient du jeton, jamais de la requête ; le diplôme est **enregistré avant d'être remis** (201 + `Location`), avec sa première version dans l'historique |
| Relire un diplôme émis | `GET /api/diplomas/{id}` | ISSUER du même établissement | ✅ Anti-IDOR : même 404 pour un diplôme inconnu ou d'un autre établissement (pas d'oracle d'existence) |
| Se connecter | `POST /api/auth/login` | Public | ✅ Même 401 pour compte inconnu ou mot de passe faux, limitation (429) |
| Vérifier l'intégrité du journal | `GET /api/audit/integrity` | AUDITEUR | ✅ Recalcule la chaîne HMAC : toute ligne modifiée ou supprimée est signalée (INTACT / BROKEN) |
| Détection d'intrusion | toutes | — | ✅ Chaque attaque détectée est journalisée et son auteur bloqué temporairement (403, 5 min) ; leurres indiscernables d'une route inconnue |
| Corps de requête mal formé | tous | — | ✅ 400 générique RFC 9457, aucun détail interne ; types JSON vérifiés avant tout traitement |
| Toute autre erreur | tous | — | ✅ Problème RFC 9457 ; erreur imprévue = 500 avec `correlationId`, détails uniquement dans le journal du serveur |
| Révocation | (base de données) | — | 🟡 Colonne prête, révocation rendue **définitive** par un trigger, et historisée automatiquement (Envers) ; endpoint de révocation à venir |
| Production | `https://www.eburseal.me` | — | ✅ `main` déployé (01/12) : TLS 1.3 seul, HSTS, CAA, SSL Labs A ; API en ligne avec base PostgreSQL de production (diplômes, journal d'audit, historique) validée par Hibernate au démarrage |

Limites connues : comptes utilisateurs encore dans un fichier hors dépôt (migration vers PostgreSQL prévue) ; détection d'intrusion par
adresse IP (un NAT partagé, comme sur un campus, peut bloquer plusieurs utilisateurs ; en IPv6, un attaquant peut changer d'adresse dans
son préfixe /64) ; **renouvellement automatique du certificat** implémenté (`deploy/tls/`) mais activation **reportée** pour économiser
les crédits AWS (Route 53), le certificat actuel étant valable jusqu'en février 2027 : activation prévue mi-janvier ; moteur de
dissimulation non commencé (B3).

## Démarche de sécurité

Toutes les exigences sont spécifiées dès la séance 2 (*Shift-Left*), puis implémentées chapitre par chapitre. Chaque
fonctionnalité a ses **cas d'abus rédigés avant d'être développée** et chaque cas d'abus est couvert par un test qui
démontre l'échec de l'attaque.

| Tag | Chapitre | Contenu |
|---|---|---|
| `v0.2-ch2` | Spécification & conception | Documents, squelette déployable, test SR-AUZ-01 (refus par défaut) |
| `v0.3-ch3` | Confidentialité, intégrité, disponibilité | Moteur DCT, signatures, chiffrement au repos, validation des fichiers |
| `v0.4-ch4` | Authentification, autorisation, vie privée | Argon2id, TOTP, JWT, RBAC, double validation |
| `v0.5-ch5` | Journalisation & erreurs | Audit chaîné, alertes, RFC 9457 |
| `v0.6-ch6` | Tests de sécurité | SAST, SCA, DAST (ZAP), tests d'abus, banc de robustesse |
| `v0.7-ch7` | Déploiement & maintenance | WildFly durci, conteneurs, sauvegardes, rotation des clés |

Signaler une vulnérabilité : voir [SECURITY.md](SECURITY.md).