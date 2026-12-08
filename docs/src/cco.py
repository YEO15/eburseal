"""Cahier conceptuel (phase 2) — conception sécurisée et modélisation des menaces d'EburSeal."""
import sys, pathlib
from vmpdf import Doc, W
import data as D
import cco_data as C
import re

HERE = pathlib.Path(__file__).parent
out = sys.argv[1] if len(sys.argv) > 1 else str(HERE.parent / "cahier_conceptuel.pdf")
d = Doc(out, "Cahier conceptuel", "Conception sécurisée et modélisation des menaces", C.VERSION, "cco")

d.cover([
    ("Projet", "EburSeal — plateforme de délivrance et de vérification de diplômes infalsifiables (Côte d'Ivoire)"),
    ("Équipe (binôme)", D.TEAM),
    ("Formation", "SUP'COM — 3<super>e</super> année cycle ingénieur, option Cybersecurity and Defense (CySeD)"),
    ("Module / encadrant", "Sécurité Applicative — Dr. Ing. Mohamed-Becha Kaâniche"),
    ("Phase de l'atelier", "Phase 2 — Conception sécurisée (séance 2 du cours : modélisation des menaces)"),
    ("Documents d'entrée", "docs/cahier_des_charges.pdf · docs/recueil_des_besoins.pdf · docs/exigences.csv"),
    ("Version / date", f"v{C.VERSION} — {C.DATE}"),
], [["1.0", "15/11/2026", "Y. T. Daouda", "Premier jet"], ["1.1", "16/11/2026", "O. Yacouba, Y. T. Daouda", "Corrections suite à la relecture croisée de O. Yacouba (8 points) : Argon2id et QIM, seuils de T-T1, verdicts, articulation AHP, état réel de la CI, menaces sur P5, DS2 et CSRF, DFD complété"], [C.VERSION, C.DATE, "Y. T. Daouda", "Chapitre « Conception du moteur de dissimulation » (tâche 28) : couches, mesures, verdict, limites connues"]])
d.h1_break = False

N = len(C.T)
crit = sum(1 for t in C.T if C.rate(t)[4] == "Critique")

# =====================================================================
d.H1("Objectifs de la conception sécurisée", newpage=True)
d.H2("Objet du document")
d.P("La phase 1 a spécifié <b>ce que</b> EburSeal doit garantir : 11 cas d'abus, 71 exigences de sécurité SMART priorisées par AHP. "
    "Ce cahier conceptuel décrit <b>comment</b> la conception y répond : il décompose l'application, identifie méthodiquement les menaces "
    "qui pèsent sur sa pile technique (Java 25, Jakarta EE 11, WildFly 42) et sur son moteur de dissimulation, évalue leur risque, "
    "puis associe à chacune des contre-mesures natives ou applicatives et les patrons de conception qui les portent.")
d.P(f"Résultat : <b>{N} menaces contextualisées</b>, chacune rattachée à un élément du diagramme de flux, à un cas d'abus de la phase 1, "
    "à une référence CAPEC ou CWE lorsqu'elle existe, et aux exigences SR-xx qui la traitent. La traçabilité phase 1 → phase 2 est donc complète.")
d.H2("Objectifs de sécurité")
d.L(["<b>Origine</b> : seul un établissement validé peut produire un diplôme jugé authentique (cas d'abus CA-01, CA-04) ;",
     "<b>Intégrité</b> : toute modification du contenu d'un diplôme émis est détectée (CA-02) ;",
     "<b>Traçabilité des copies</b> : chaque copie est liée à son destinataire, sans exposer la vie privée du titulaire (CA-03, CA-09) ;",
     "<b>Responsabilité</b> : chaque émission, validation et révocation est imputable et non répudiable (CA-10) ;",
     "<b>Disponibilité</b> : la vérification résiste aux fichiers piégés et aux rafales de requêtes (CA-08, CA-11)."])
d.H2("Actifs à protéger (repris de la phase 1)")
d.table([["Actif", "Description", "C", "I", "D"]] +
        [[f"{a[0]} — {a[1]}", a[2], str(a[3]), str(a[4]), str(a[5])] for a in D.ASSETS],
        [4.6, 10.4, 0.8, 0.8, 0.8])
d.P("Échelle de besoin de 1 (faible) à 4 (critique). Les actifs A2 (clés), A4 (identifiants) et A6 (table des partages) "
    "sont les plus exposés : leur compromission rendrait toute marque contrefaisable ou toute copie intraçable.")

# =====================================================================
d.H1("Revue de l'application")
d.H2("Décomposition : diagramme de flux de données")
d.P("La revue part de l'architecture du cahier des charges, redessinée sous forme de diagramme de flux de données (DFD). "
    "Chaque élément y est un candidat à l'analyse STRIDE ; chaque flux qui franchit une <b>frontière de confiance</b> (pointillés) "
    "est un point où l'attaquant peut injecter, intercepter ou usurper.")
d.img(str(HERE / "diagrams" / "dfd.png"), W * 0.9, "Figure 1 — Diagramme de flux de données d'EburSeal et frontières de confiance")
d.table([["Élément", "Type", "Rôle", "Frontière"]] + [[e[0], e[1], e[2], e[3]] for e in C.ELEMENTS], [1.4, 3.0, 11.2, 1.8])
d.H2("Frontières de confiance")
d.table([["Frontière", "Limite", "Règle de conception"]] + [[b[0], b[1], b[2]] for b in C.BOUNDARIES], [1.8, 5.0, 10.6])
d.H2("Points d'entrée")
d.L(["<b>Authentification</b> : /api/auth/{activate, login, refresh, logout, reset, mfa} — exposés à Internet (TB1) ;",
     "<b>Émission</b> : /api/diplomas, …/{id}/validate, …/{id}/revoke, /api/batches — dépôt de fichiers (TB3) ;",
     "<b>Vérification</b> : /api/verify — public, anonyme, coûteux en calcul : le point d'entrée le plus exposé ;",
     "<b>Titulaire et vérificateur</b> : /api/wallet, /api/shares, /api/inbox, /api/reports — accès à des ressources nominatives ;",
     "<b>Administration</b> : /api/admin/**, /api/audit/** — et l'interface de management de WildFly (port 9990), à ne jamais exposer ;",
     "<b>Chaîne de production</b> : dépôt GitHub, pull requests, dépendances Maven et npm (X1)."])

# =====================================================================
d.H1("Méthode d'analyse des menaces")
d.H2("Choix de la méthode")
d.P("Nous retenons <b>STRIDE appliqué élément par élément</b> du DFD (le modèle présenté en cours), complété par les références "
    "<b>CAPEC</b> (profils d'attaque) et <b>CWE</b> (faiblesses), et par un passage <b>LINDDUN</b> ciblé sur la vie privée (section 8).")
d.table([["Méthode", "Ce qu'elle apporte", "Décision pour EburSeal"],
         ["STRIDE", "Couverture systématique des 6 propriétés (authentification, intégrité, non-répudiation, confidentialité, disponibilité, autorisation) sur chaque élément",
          "<b>Retenue</b> comme méthode principale"],
         ["CAPEC / CWE", "Ancrage de chaque menace dans une base de connaissance mondiale, et donc vérifiable",
          "<b>Retenue</b> en référence de chaque menace"],
         ["PASTA", "7 étapes centrées sur le risque métier et la simulation d'attaques",
          "Non retenue : l'alignement métier est déjà assuré par SQUARE et les cas d'abus (phase 1), et l'impact métier est noté par OWASP Risk Rating ; PASTA serait disproportionné pour un binôme"],
         ["LINDDUN", "Menaces sur la vie privée", "<b>Retenue en complément</b>, limitée à l'actif A8 (données des titulaires)"]],
        [2.6, 7.2, 7.6])
d.H2("Format de documentation d'une menace")
d.P("Chaque menace suit le modèle du cours : description, cible, technique d'attaque, cote de risque, contre-mesures. "
    "La cote est laissée vide à l'identification (section 4) et calculée à l'évaluation (section 5).")
d.box("une menace est rejetée si elle ne nomme pas un élément précis d'EburSeal, une technique d'attaque réaliste et une conséquence "
      "sur un actif identifié. Les formulations génériques (« mot de passe faible », « sécuriser l'API ») sont exclues.",
      "Règle de rédaction")

# =====================================================================
d.H1("Matrice STRIDE contextualisée")
d.H2("Vue d'ensemble : menaces par élément")
letters = ["S", "T", "R", "I", "D", "E"]
rows = [["Élément"] + letters]
for e in C.ELEMENTS:
    ids = [", ".join(t["id"].replace("T-", "") for t in C.T if t["el"] == e[0] and t["s"] == L) or "—" for L in letters]
    rows.append([e[0]] + ids)
d.table(rows, [2.0] + [2.566] * 6)
d.P("Lecture : S = usurpation, T = falsification, R = répudiation, I = divulgation, D = déni de service, E = élévation de privilèges. "
    "Les cases vides ont été examinées : aucune menace réaliste n'y a été retenue.", "note")

names = {"S": "Spoofing — usurpation d'identité (authentification)", "T": "Tampering — falsification (intégrité)",
         "R": "Repudiation — répudiation (non-répudiation)", "I": "Information disclosure — divulgation (confidentialité)",
         "D": "Denial of service — déni de service (disponibilité)", "E": "Elevation of privilege — élévation de privilèges (autorisation)"}
for L in letters:
    d.H2(names[L])
    d.table([["ID", "Menace (description, cible)", "Technique d'attaque", "Réf. / CA"]] +
            [[t["id"], f"<b>{t['titre']}</b> ({t['el']}). {t['desc']}", t["tech"], f"{t['ref']}<br/>{t['ca']}"]
             for t in C.T if t["s"] == L],
            [1.3, 10.0, 3.4, 2.7], keep=False, small=True)

# =====================================================================
d.H1("Évaluation et priorisation des risques")
d.H2("Pourquoi DREAD n'est pas retenu")
d.P("Le cours présente DREAD (Dommages, Reproductibilité, Exploitabilité, utilisateurs Affectés, Découvrabilité), noté de 1 à 3 sur chaque critère. "
    "Nous l'écartons pour cinq raisons :")
d.L(["<b>Subjectivité</b> : les niveaux ne sont pas définis par des critères observables ; deux analystes notent différemment la même menace, "
     "et un même analyste varie d'une séance à l'autre. Le score n'est donc pas reproductible ;",
     "<b>Découvrabilité</b> : le critère récompense l'obscurité. Une faille « difficile à trouver » voit son risque baisser, alors qu'un attaquant "
     "motivé (ici, un réseau de faussaires) finira par la trouver : c'est de la sécurité par l'obscurité ;",
     "<b>Mélange des dimensions</b> : la somme additionne des critères de vraisemblance (R, E, D) et d'impact (D, A) avec le même poids, "
     "au lieu de croiser vraisemblance et impact comme le prévoit la formule du cours (cote = probabilité × dommages) ;",
     "<b>Échelle saturée</b> : avec 5 critères notés de 1 à 3, la plupart des menaces sérieuses tombent en « High ». Dans l'exemple du cours, "
     "l'écoute réseau (12) et l'injection SQL (14) reçoivent la même cote, ce qui n'aide pas à prioriser ;",
     "<b>Abandon par son créateur</b> : Microsoft, qui avait introduit DREAD, a cessé de l'utiliser dans son propre cycle de développement sécurisé. "
     "La méthode est considérée comme obsolète."])
d.H2("Méthode retenue : OWASP Risk Rating")
d.P("OWASP Risk Rating répond à ces défauts : chaque facteur est noté de 0 à 9 sur une <b>échelle décrite</b>, la vraisemblance et l'impact "
    "sont évalués <b>séparément</b>, puis croisés dans une matrice. Surtout, il intègre l'<b>impact métier</b> (réputation, conformité, vie privée), "
    "décisif pour EburSeal : une seule fraude réussie détruit la confiance dans tous les diplômes de la plateforme.")
d.table([["Dimension", "Facteurs (notés de 0 à 9)"],
         ["Vraisemblance — agent de menace", "Compétence requise (SK), motivation (MO), opportunité (OP), taille du groupe d'attaquants (SZ)"],
         ["Vraisemblance — vulnérabilité", "Facilité de découverte (ED), facilité d'exploitation (EE), notoriété (AW), détection d'intrusion (ID)"],
         ["Impact technique", "Confidentialité (C), intégrité (I), disponibilité (A), traçabilité (AC)"],
         ["Impact métier", "Financier (FD), réputation (RD), non-conformité (NC), atteinte à la vie privée (PV)"]],
        [5.0, 12.4])
d.P("Vraisemblance = moyenne des 8 facteurs ; impact = moyenne de l'impact technique et de l'impact métier, en retenant le plus défavorable des deux. "
    "Chaque moyenne est classée Faible (&lt; 3), Moyen (3 à &lt; 6) ou Élevé (≥ 6), puis la sévérité est lue dans la matrice OWASP :")
d.table([["Impact \\ Vraisemblance", "Faible", "Moyenne", "Élevée"],
         ["Élevé", "Moyenne", "Élevée", "Critique"],
         ["Moyen", "Faible", "Moyenne", "Élevée"],
         ["Faible", "Note", "Faible", "Moyenne"]], [5.0, 4.13, 4.13, 4.13])
d.box("les notes décrivent le risque <b>inhérent</b>, c'est-à-dire l'application sans les contre-mesures prévues, car c'est ce risque qui justifie "
      "chaque contre-mesure. La colonne « risque résiduel » donne le niveau attendu une fois les exigences SR-xx implémentées ; il sera "
      "confirmé par les tests d'abus (SR-TST-04).", "Risque inhérent et risque résiduel")

ex = next(t for t in C.T if t["id"] == "T-D1")
Lx, Itx, Ibx, Ix, Sx = C.rate(ex)
d.H2("Exemple détaillé : T-D1, saturation de la heap par un PDF piégé")
lab = ["SK", "MO", "OP", "SZ", "ED", "EE", "AW", "ID"]
just = ["outil public pour forger le PDF", "nuire, sans gain direct", "portail public, aucun compte", "tout Internet",
        "comportement de PDFBox documenté", "un fichier suffit", "attaque connue", "erreur visible, pas d'alerte dédiée"]
d.table([["Facteur", "Note", "Justification"]] + [[lab[i], str(ex["L"][i]), just[i]] for i in range(8)] +
        [["<b>Vraisemblance</b>", f"<b>{Lx:.2f}</b>", f"<b>{C.level(Lx)}</b>"]], [3.0, 2.0, 12.4], keep=True)
d.table([["Impact", "Notes", "Moyenne"],
         ["Technique (C, I, A, AC)", " / ".join(map(str, ex["It"])), f"{Itx:.2f}"],
         ["Métier (FD, RD, NC, PV)", " / ".join(map(str, ex["Ib"])), f"{Ibx:.2f}"],
         ["<b>Impact retenu</b>", "le plus défavorable", f"<b>{Ix:.2f} — {C.level(Ix)}</b>"]], [5.0, 6.4, 6.0])
d.P(f"Vraisemblance {C.level(Lx).lower()} × impact {C.level(Ix).lower()} → sévérité inhérente <b>{Sx}</b>. "
    "Les contre-mesures (dimensions lues avant le rendu, file bornée, redémarrage automatique) ramènent le risque résiduel à <b>faible</b>.")

d.H2("Résultats pour l'ensemble des menaces")
rated = sorted(C.T, key=lambda t: (C.ORDER[C.rate(t)[4]], -C.rate(t)[0]))
d.table([["ID", "Menace", "Vrais.", "Impact", "Sévérité inhérente", "Résiduel"]] +
        [[t["id"], t["titre"], f"{C.rate(t)[0]:.1f}", f"{C.rate(t)[3]:.1f}", C.rate(t)[4], t["resid"]] for t in rated],
        [1.3, 8.4, 1.5, 1.5, 2.6, 2.1], keep=False, small=True)
crit_names = ", ".join(f"{t['id']} ({t['titre'][0].lower() + t['titre'][1:]})" for t in rated if C.rate(t)[4] == "Critique")
nres = sum(1 for t in C.T if t["resid"].startswith("Moyen"))
d.P(f"{crit} menaces sont critiques avant contre-mesures : {crit_names}. Elles sont traitées en priorité, dès le chapitre 3 du cours. "
    f"{nres} risques résiduels restent <b>moyens</b> : ils sont discutés en section 9.")

d.H2("Articulation avec la priorisation AHP de la phase 1")
d.P("Les deux méthodes ne notent pas la même chose. L'<b>AHP</b> de la phase 1 classe les <b>exigences</b> (P1, P2, P3) selon trois critères pondérés : "
    "risque couvert (0,637), obligation (0,258) et facilité (0,105), avec un ratio de cohérence de 0,033. <b>OWASP Risk Rating</b> note ici les <b>menaces</b>. "
    "Elles s'articulent ainsi : la sévérité d'une menace alimente le critère « risque couvert » des exigences qui la traitent. "
    "Règle de cohérence : toute menace de sévérité critique ou élevée doit être couverte par au moins une exigence P1.")
PR = {r[0]: p for r, sc, p in D.prioritized()}
chk = []
for t in rated:
    if C.rate(t)[4] in ("Critique", "Élevée"):
        ids = re.findall(r"SR-[A-Z]+-\d+", t["sr"])
        best = min((PR.get(i, "P3") for i in ids), default="—")
        chk.append((t, ids, best))
gaps = [(t, ids, b) for t, ids, b in chk if b != "P1"]
d.P(f"Vérification : {len(chk) - len(gaps)} des {len(chk)} menaces critiques ou élevées respectent cette règle. Les écarts sont :")
d.table([["Menace", "Sévérité", "Exigences et priorité AHP", "Décision"]] +
        [[t["id"] + " " + t["titre"], C.rate(t)[4], ", ".join(f"{i} ({PR.get(i, '?')})" for i in ids),
          "Reclasser " + ids[0] + " en P1"] for t, ids, b in gaps],
        [6.0, 2.2, 5.6, 3.6])
d.P("Ces reclassements, reportés dans le recueil v1.1, illustrent la gestion des exigences : la modélisation des menaces de la phase 2 "
    "corrige la priorisation de la phase 1.")
d.H2("Et CVSS ?")
d.P("CVSS note une <b>vulnérabilité existante</b> dans un logiciel déployé (vecteur d'attaque, complexité, privilèges requis…). Il ne mesure pas "
    "l'impact métier et s'applique mal à une menace de conception, qui n'a pas encore de code. Nous l'utilisons donc là où il est pertinent : "
    "dans la CI, l'analyse des dépendances bloque toute bibliothèque affectée d'une vulnérabilité de score CVSS ≥ 7 (SR-TST-02), et les failles "
    "trouvées en tests de sécurité (chapitre 6) seront notées en CVSS.")

# =====================================================================
d.H1("Contre-mesures")
d.P("Pour chaque menace, on distingue les contre-mesures <b>natives</b>, fournies par la plateforme (Jakarta EE 11, WildFly 42, Java 25), "
    "et les contre-mesures <b>applicatives</b>, que nous développons. Privilégier le natif réduit le code de sécurité écrit à la main, donc les erreurs.")
d.table([["ID", "Natives (plateforme)", "Applicatives (EburSeal)", "Exigences"]] +
        [[t["id"], t["nat"], t["app"], t["sr"]] for t in C.T],
        [1.3, 4.6, 8.3, 3.2], keep=False, small=True)
d.H2("Mécanismes natifs de la pile mobilisés")
d.table([["Mécanisme", "Composant", "Menaces traitées"],
         ["@RolesAllowed / @DenyAll, HttpAuthenticationMechanism", "Jakarta Security 4.0", "T-S1, T-S3, T-E1, T-E2"],
         ["Realms, TLS, credential store", "WildFly Elytron", "T-S1, T-I4"],
         ["max-post-size, délais, limitation des requêtes", "Undertow (WildFly)", "T-S2, T-D3, T-D4"],
         ["Validation déclarative des DTO", "Jakarta Validation 3.1", "T-T4, T-R3, T-E4"],
         ["Requêtes paramétrées, référentiels", "Jakarta Persistence 3.2 / Jakarta Data 1.0", "T-T4"],
         ["ManagedExecutorService à file bornée", "Jakarta Concurrency 3.1", "T-D1, T-D2, T-D3"],
         ["Sérialisation JSON sans désérialisation Java", "Jakarta JSON Binding / JSON Processing", "T-E4"],
         ["Ed25519, AES-256-GCM, SecureRandom", "JCA de Java 25", "T-S4, T-R1, T-I4"],
         ["Filtre de désérialisation (JEP 290), -XX:+ExitOnOutOfMemoryError", "JVM Java 25", "T-E4, T-D1"],
         ["Lecture d'en-tête avant décodage (ImageReader)", "javax.imageio", "T-D2"]],
        [6.2, 5.2, 6.0])

# =====================================================================
d.H1("Conception architecturale détaillée")
d.H2("Défense en profondeur, couche par couche")
d.P("Le cours rappelle qu'une sécurité à un seul niveau ne suffit pas. Chaque couche d'EburSeal porte ses propres contrôles, "
    "de sorte qu'une défaillance isolée ne suffit pas à compromettre un diplôme.")
d.table([["Couche", "Contrôles", "Exigences"],
         ["Navigateur (PWA)", "Jeton en mémoire, CSP stricte, aucun HTML injecté, cache limité aux ressources statiques", "SR-AUT-07, INT-05, CON-05"],
         ["Transport", "TLS 1.3, HSTS, anti-CSRF sur le seul endpoint à cookie", "SR-CON-01, INT-06"],
         ["Serveur (WildFly / Undertow)", "Taille des requêtes, délais, management sur 127.0.0.1, en-têtes de sécurité", "SR-DIS-03, DEP-01, DEP-03"],
         ["API (Jakarta REST + Security)", "Refus par défaut, rôles déclarés, limitation de débit, erreurs RFC 9457", "SR-AUZ-01, DIS-01, ERR-01"],
         ["Services métier", "Contrôle d'appartenance, double validation, quotas, verdict en mode sûr", "SR-AUZ-02 à 04, ERR-02"],
         ["Moteur de dissimulation", "File bornée, trois couches sur blocs disjoints, signature + chiffrement du sceau", "SR-DIS-02, DIM-01 à 06"],
         ["Données", "Chiffrement au repos, clés chiffrées par la clé maître, requêtes paramétrées, journal chaîné", "SR-CON-02, 03, INT-04, NRP-03"],
         ["Chaîne de production", "<b>Actifs</b> : revue croisée, CI (build et tests, Dependency-Check, npm audit, gitleaks), protection de main, Dependabot, CodeQL, push protection. <b>Prévus au chapitre 6</b> : SAST dans la CI (SpotBugs + FindSecBugs), DAST", "SR-TST-01 à 05"]],
        [3.8, 9.6, 4.0])
d.H2("Patrons de conception de sécurité")
d.table([["Patron", "Problème traité", "Mise en œuvre dans EburSeal", "Menaces"],
         ["Point d'accès unique (Single Access Point)", "Multiplication des chemins d'authentification", "Un seul HttpAuthenticationMechanism (JWT ES256) pour toute l'API", "T-S3"],
         ["Refus par défaut (Fail-safe defaults)", "Endpoint oublié", "@DenyAll au niveau de la classe, rôles explicites ; test de build", "T-E2"],
         ["Point d'application de la politique (Policy Enforcement Point)", "Contrôle d'appartenance dispersé ou oublié", "Intercepteur CDI @OwnershipCheck appliqué à toutes les ressources nominatives", "T-E1"],
         ["Double contrôle (Four-eyes / séparation des tâches)", "Émission frauduleuse par un initié", "Validateur ≠ préparateur ; administrateur sans droit d'émission ; auditeur en lecture seule", "T-E3, T-R2"],
         ["Objet de transfert de données (DTO)", "Affectation de masse", "Records Java en entrée, sans champ statut, propriétaire ni rôle", "T-T4"],
         ["Filtre d'interception (Intercepting Filter)", "Contrôles transverses oubliés", "ContainerRequestFilter : limitation de débit, identifiant de corrélation", "T-S2, T-D3"],
         ["Cloison étanche (Bulkhead)", "Un traitement coûteux bloque tout le serveur", "Pool d'exécution dédié et borné pour l'image, séparé des fils HTTP", "T-D1, T-D2, T-D3"],
         ["Désarmement et reconstruction (CDR)", "Contenu actif caché dans un fichier", "Rastérisation du PDF : seul un nouveau fichier reconstruit est conservé", "T-D1, T-I5"],
         ["Chiffrement d'enveloppe", "Fuite de la base", "Clé de données par établissement, chiffrée par la clé maître du credential store", "T-I4"],
         ["Journal sécurisé (Secure Logger)", "Effacement ou falsification des traces", "Entrées JSON chaînées par SHA-256, stockage en ajout seul", "T-R2, T-R3"],
         ["Échec sécurisé (Fail securely)", "Erreur interprétée comme succès", "Toute exception pendant une vérification donne « indéterminé », jamais « authentique »", "T-T1"]],
        [3.7, 3.6, 7.6, 2.5], keep=False, small=True)
d.H2("Chaîne de vérification sécurisée")
d.P("La vérification publique est le point d'entrée le plus exposé. Ses contrôles s'enchaînent du moins coûteux au plus coûteux : "
    "un fichier piégé est rejeté avant d'atteindre le décodeur, et toute erreur conduit à un refus.")
d.img(str(HERE / "diagrams" / "verify_pipeline.png"), W * 0.95, "Figure 2 — Ordre des contrôles de la vérification")
d.H2("Garantie à la compilation : le verdict en Java 25")
d.P("SR-DIM-05 définit trois verdicts : authentique, non authentique, indéterminé ; un diplôme révoqué est « non authentique », motif affiché (BF-EMI-04). "
    "Pour que « indéterminé » ne puisse jamais être traité comme « authentique » (SR-ERR-02), le verdict est un type scellé. "
    "Le compilateur de Java 25 impose alors de traiter chaque cas dans un switch : un cas oublié est une erreur de compilation, pas une faille.")
code = ["sealed interface Verdict permits Authentique, NonAuthentique, Indetermine {}",
        "record Authentique(UUID diplome, Instant emission) implements Verdict {}",
        "record NonAuthentique(Motif motif) implements Verdict {}  // MARQUES_ABSENTES, SIGNATURE_INVALIDE, REVOQUE…",
        "record Indetermine(String raison) implements Verdict {}",
        "",
        "String libelle = switch (verdict) {        // exhaustif, vérifié à la compilation",
        "    case Authentique a    -&gt; \"Diplôme authentique\";",
        "    case NonAuthentique n -&gt; \"Diplôme non authentique : \" + n.motif().libelle();",
        "    case Indetermine i    -&gt; \"Vérification impossible : document à contrôler\";",
        "};"]
d.box('<font name="M" size="8.3">' + "<br/>".join(l.replace(" ", "&nbsp;") for l in code) + "</font>", None)

# =====================================================================
d.H1("Complément vie privée (LINDDUN ciblé)")
d.P("EburSeal traite des données personnelles (actif A8) soumises à la loi ivoirienne n° 2013-450. STRIDE couvre la confidentialité, "
    "mais pas les atteintes propres à la vie privée ; nous appliquons donc LINDDUN aux seules catégories pertinentes.")
d.table([["Catégorie", "Menace", "Contre-mesure", "Exigences"]] + [list(x) for x in C.LINDDUN], [2.8, 5.8, 5.8, 3.0])

# =====================================================================
d.H1("Conception du moteur de dissimulation (tâche 28)", newpage=True)
d.P("Ce chapitre décrit le moteur <b>tel qu'il est implémenté</b> dans le module <i>moteur</i> (classes citées entre parenthèses) et vérifié par la CI. "
    "Les chiffres sont des <b>mesures</b> des tests et du banc (tâche 8), pas des objectifs. Les limites connues sont listées à la fin, sans les minimiser.")
d.H2("Deux chaînes : émettre et vérifier")
d.table([["N°", "Émission (POST /api/diplomas)", "Vérification (POST /api/verify, fichier)"],
         ["1", "Corps strict, établissement pris dans le jeton, clé active du coffre", "Fichier validé : JPEG, PNG ou PDF propre d'une page, 10 Mo au plus (tâche 12)"],
         ["2", "Page composée : modèle de l'établissement + texte + QR code", "PDF rastérisé à 300 dpi (PdfRasterizer) ; image prise telle quelle"],
         ["3", "Diplôme signé Ed25519 par la clé de l'établissement (DiplomaIssuer)", "Lecture du sceau ; à défaut, réalignement (Realignment)"],
         ["4", "Scellement : sceau, filigrane, empreinte (DctEngine.seal)", "Lecture du filigrane, de l'empreinte et de la zone du nom"],
         ["5", "PDF d'une page : une image JPEG qualité 95 (DiplomaPdf)", "Signature vérifiée avec la clé du kid lu dans le sceau"],
         ["6", "Diplôme, copie et audit enregistrés en une transaction, puis PDF rendu", "Registre : compte seulement s'il contient exactement le diplôme du sceau"],
         ["7", "—", "Verdict par FailClosedVerdictPolicy ; réponse sans titulaire, copie ni score"]],
        [1.3, 7.9, 8.2], small=True)
d.P("Tout le travail d'image (composition, scellement, rastérisation, lecture) s'exécute dans <b>BoundedImaging</b> (tâche 27) : nombre de tâches simultanées "
    "et durée bornés, 503 si le moteur est occupé. Le moteur est sans état et sûr en concurrence : une seule instance sert toutes les requêtes.")

d.H2("Domaine d'insertion : une relation entre deux coefficients DCT")
d.P("La page est découpée en blocs 8×8 de luminance (LumaBlocks). Chaque bloc porte <b>un bit</b>, codé par l'<b>ordre</b> de deux coefficients DCT de même fréquence, "
    "(u=2, v=1) et (u=1, v=2) (CoefficientPair) : bit 1 si le premier dépasse le second d'au moins la marge, bit 0 dans le cas inverse. "
    "Écrire déplace chaque coefficient de la moitié de l'écart manquant, en sens opposé : c'est la plus petite modification qui atteint la marge, et un bloc déjà dans le bon ordre n'est pas touché. "
    "Le coefficient continu (luminosité moyenne) n'est jamais modifié.")
d.P("<b>Pourquoi une relation et non une valeur</b> : la compression JPEG et le redimensionnement modifient les deux coefficients d'une même fréquence presque de la même façon ; "
    "le signe de leur différence résiste bien mieux que chaque valeur. Mesures du prototype : 0 % de bits faux après JPEG 75 avec une marge de 40, 0,4 % après une réduction à 75 % avec une marge de 32. "
    "<b>Marge retenue : 32</b> (PSNR de 44 dB avec 6 répétitions).")

d.H2("Placement secret et couches disjointes")
d.P("L'ordre des blocs est une permutation secrète (KeyedPermutation) : Fisher-Yates alimenté par HMAC-SHA256 (clé plateforme PLACEMENT, étiquette, compteur), "
    "avec rejet pour que chaque ordre soit équiprobable. Même clé et même nombre de blocs donnent le même ordre sur toutes les JVM. "
    "Les couches prennent des tranches successives de cet ordre : <b>aucun bloc n'est partagé</b>.")
d.table([["Couche", "Blocs (tranche de l'ordre secret)", "Contenu", "Clé"],
         ["Sceau (tâche 3)", "0 à 48 959 (4 mots RS × 255 octets × 8 bits × 6 répétitions)", "Diplôme signé + profil de la zone du nom", "Plateforme SEAL_ENCRYPTION"],
         ["Filigrane (tâche 2)", "48 960 à 49 983 (1 024)", "Motif secret de l'établissement", "Établissement WATERMARK"],
         ["Empreinte (tâche 4)", "49 984 à 50 623 (640 = 64 bits × 10)", "Copy-Id de la copie", "Établissement FINGERPRINT"]],
        [3.0, 6.2, 4.4, 3.8], small=True)
d.P("Total : 50 624 blocs. La plus petite page acceptée (1800 × 1800 px, 50 625 blocs) les contient tous ; une page A4 à 300 dpi en compte 135 780.")

d.H2("Les couches")
d.H3("Sceau : le diplôme signé, caché et chiffré")
d.L(["<b>Codage</b> (SealCodec) : format binaire strict du diplôme signé et du profil de la zone du nom ; tout octet inattendu est refusé à la lecture.",
     "<b>Chiffrement</b> (SealCipher) : AES-256-GCM, nonce aléatoire, données associées « eburseal.seal.v1 » ; un sceau modifié ou fabriqué sans la clé ne se déchiffre pas.",
     "<b>Correction d'erreurs</b> (ReedSolomon, SealFrame) : RS(255,191) sur GF(256), polynôme 0x11D (Berlekamp-Massey, Chien, Forney) : 32 octets réparables par mot de code.",
     "<b>Répétition</b> (SealLayer) : chaque bit écrit 6 fois ; à la lecture, les valeurs souples des 6 copies sont additionnées avant de décider.",
     "<b>La signature n'est pas vérifiée par le moteur</b> : un sceau qui se déchiffre prouve qu'il vient de la plateforme, pas que l'établissement l'a signé. "
     "La signature Ed25519 est vérifiée ensuite, avec la clé du kid écrit dans le sceau ; une clé retirée par rotation vérifie encore ce qu'elle a signé."])
d.H3("Filigrane : qui a émis")
d.P("1 024 bits secrets = HMAC-SHA256(clé WATERMARK de l'établissement, étiquette, n) (WatermarkLayer). La lecture est une <b>corrélation</b> : le sceau nomme l'établissement, "
    "on vérifie seulement si <i>son</i> motif est présent en comptant les blocs dont le signe concorde. Avec une autre clé, la concordance est due au hasard : 50 %, écart-type 1,6 % pour 1 024 blocs.")
d.table([["Seuil", "Lecture", "Mesuré (page de test)"],
         ["≥ 75 %", "PRESENT", "page authentique : 99,9 à 100 %, y compris après JPEG 75 et réduction à 75 %"],
         ["60 à 75 %", "UNREADABLE (zone grise)", "—"],
         ["&lt; 60 %", "ABSENT", "autre clé ou page non marquée : environ 51 %"]],
        [2.6, 4.4, 10.4], small=True)
d.H3("Empreinte : à qui la copie a été remise")
d.P("Copy-Id de 64 bits, masqué par un OU exclusif avec 64 bits secrets HMAC-SHA256(clé FINGERPRINT, étiquette), chaque bit écrit 10 fois (FingerprintLayer). "
    "Le Copy-Id n'est rendu que si, en moyenne, au moins <b>85 %</b> des copies concordent avec leur bit ; sinon rien : le moteur n'invente jamais un Copy-Id. "
    "Mesures : 99,7 à 99,8 % sur une page marquée (aussi après JPEG 75 et réduction à 75 %), 58,6 % sur une page non marquée. "
    "Sans la clé, les bits paraissent aléatoires : personne ne peut lire un Copy-Id ni en écrire un choisi. Le Copy-Id <b>n'est jamais montré</b> au public (SR-DIM-08).")
d.H3("Zone du nom : un nom remplacé sur un vrai diplôme")
d.P("Le nom n'est ni signé ni stocké (vie privée). Sans contrôle, un faussaire pourrait imprimer son nom sur le diplôme authentique d'un camarade : sceau et filigrane, répartis sur toute la page, resteraient lisibles. "
    "Au scellement, la zone du nom est découpée en 48 bandes verticales ; la quantité d'encre de chaque bande est gardée sur 4 bits, dans le sceau chiffré (NameZoneCheck, #84). "
    "À la vérification, le profil est mesuré à nouveau : écart ≤ 2,0 PRESENT, ≥ 3,5 ABSENT (verdict FORGED), entre les deux UNREADABLE. "
    "Mesures du banc (8 noms) : vrais diplômes sous 0,82 après JPEG 50, réduction à 50 %, impression-numérisation ou décalage de 14 px ; nom remplacé, même proche, à 4,0 ou plus.")

d.H2("Réalignement, première version (tâche 6)")
d.P("L'ordre secret dépend du nombre de blocs : une page lue à une autre taille perd son sceau. Toute page émise a un grand côté de 3 508 px (A4 à 300 dpi). "
    "Si la page telle quelle ne donne pas de sceau, elle est redimensionnée (bicubique, proportions gardées) pour retrouver ce grand côté ; comme le petit côté n'est connu qu'au pixel près, "
    "on essaie la taille arrondie, puis un bloc de moins et un bloc de plus (Realignment). C'est le sceau décodé (Reed-Solomon puis AES-GCM) qui prouve l'alignement. "
    "Mesures : relecture complète (sceau, filigrane, Copy-Id) après réduction à 75 % et 60 %, agrandissement à 125 %, réduction puis JPEG 75 ; "
    "pire cas, une image sans sceau : 1 + 3 tentatives, 1,2 s.")

d.H2("Le verdict (tâche 7)")
d.P("FailClosedVerdictPolicy applique les règles dans cet ordre ; la première qui s'applique donne le verdict. Toute preuve manquante abaisse la réponse, jamais l'inverse.")
d.table([["Ordre", "Condition", "Verdict"],
         ["1", "Page non alignée ou sceau illisible", "UNDETERMINED"],
         ["2", "Signature invalide (sceau modifié ou mauvaise clé)", "FORGED"],
         ["3", "Signature non vérifiable (kid inconnu, erreur serveur)", "UNDETERMINED"],
         ["4", "Filigrane ABSENT (sceau copié sur une autre page) ou zone du nom ABSENT (nom remplacé)", "FORGED"],
         ["5", "Diplôme révoqué au registre", "REVOKED (avec revokedAt)"],
         ["6", "Diplôme inconnu du registre, ou différent de celui du sceau", "UNDETERMINED"],
         ["7", "Filigrane ou zone du nom UNREADABLE", "UNDETERMINED"],
         ["8", "Sinon : aligné, sceau, signature valide, filigrane et nom PRESENT, diplôme actif", "AUTHENTIC"]],
        [1.4, 11.6, 4.4], small=True)
d.P("REVOKED passe <b>après</b> le contrôle du filigrane : un sceau copié depuis un diplôme révoqué sur une page fabriquée est d'abord un faux. "
    "Un diplôme inconnu au registre mais correctement signé n'est pas FORGED : la clé de l'établissement l'a signé, c'est le registre qu'il faut examiner.")

d.H2("Le PDF émis")
d.P("Une seule image JPEG qualité 95, insérée telle quelle (pas de seconde compression), sans métadonnées (ni titre, ni auteur, ni XMP : le nom n'existe que dans les pixels). "
    "La page est plus grande d'un demi-pixel : PDFBox arrondit à l'entier inférieur au rendu, et avec la taille exacte une page de 2 480 px revenait à 2 479 px, une colonne de blocs était perdue et le sceau illisible "
    "(défaut trouvé par le test theSealSurvivesThePdf). La CI d'intégration vérifie de bout en bout, sur WildFly : PDF émis → AUTHENTIC, puis après révocation → REVOKED avec sa date.")

d.H2("Limites connues")
d.P("Ces limites sont assumées pour cette version ; aucune ne peut conduire à un verdict AUTHENTIC à tort, sauf la première, qui n'est pas un faux.")
d.table([["Limite", "Conséquence", "Piste"],
         ["Copie intégrale d'un vrai diplôme (photocopie, fichier transmis)", "AUTHENTIC : c'est le vrai diplôme. Le contrôle porte sur la personne qui le présente", "Partage nominatif ; Copy-Id pour tracer la fuite"],
         ["Page coupée, décalée, tournée ou photographiée en perspective", "Sceau illisible : UNDETERMINED, jamais AUTHENTIC (testé)", "Motif de synchronisation (clé SYNC_PATTERN déjà réservée), détection des coins"],
         ["Page émise à une autre taille que 3 508 px de grand côté, puis redimensionnée", "Le réalignement vise 3 508 px : UNDETERMINED", "Garder la taille dans les métadonnées de vérification, ou essayer plusieurs tailles standards"],
         ["Faussaire adaptatif sur la zone du nom", "Avec la page d'origine, il peut mesurer le profil et ajouter des marques légères pour l'imiter (profil à une dimension)", "Grille à deux dimensions : demande plus d'octets que le sceau n'en laisse (3 libres)"],
         ["Changement de nom qui garde l'encre de chaque bande (accent, voyelle de même largeur)", "Non détecté ; ne permet pas d'utiliser le diplôme d'une autre personne", "—"],
         ["Collusion de plusieurs copies", "En comparant des copies, on peut brouiller l'empreinte : Copy-Id illisible. Sceau, filigrane et verdict ne changent pas, seul le traçage est perdu", "Codes anti-collusion (Tardos)"],
         ["Oracle de vérification", "La vérification publique permet d'essayer des retouches ; enlever une marque donne UNDETERMINED, jamais AUTHENTIC, et aucun score n'est rendu (SR-DIM-09)", "Limitation de débit dédiée à la vérification de fichiers"],
         ["Impression puis numérisation, photos réelles", "Non mesuré par les tests automatiques (pages synthétiques) ; le banc couvre JPEG et redimensionnement", "Campagne de mesures sur papier"],
         ["Clés plateforme communes (placement, chiffrement du sceau)", "Leur vol permet de lire les sceaux de tous les établissements, pas de signer (la signature reste par établissement)", "Rotation des clés plateforme, versionnée dans le sceau"],
         ["Copy-Id lu mais pas encore exploité", "La route de nouvelle copie n'est pas servie (#99) ; le Copy-Id lu n'est pas encore journalisé", "Journaliser le Copy-Id lu pour l'établissement (jamais au public)"]],
        [4.4, 7.6, 5.4], small=True, keep=False)

d.H2("Tests de référence")
d.table([["Classe de test", "Ce qu'elle prouve"],
         ["CoefficientPairTest, Dct8x8Test, LumaBlocksTest", "Domaine d'insertion : un bit par bloc, DCT inversible, le coefficient continu intact"],
         ["KeyedPermutationTest", "Ordre déterministe par clé, différent entre clés, sans biais"],
         ["SealCodecTest, SealCipherTest, ReedSolomonTest, SealFrameTest, SealLayerTest", "Sceau : format strict, GCM refuse toute modification, réparation RS, lecture après JPEG et redimensionnement"],
         ["WatermarkLayerTest, FingerprintLayerTest", "Filigrane et empreinte : présence avec la bonne clé, absence avec une autre, robustesse, pages trop petites"],
         ["NameZoneCheckTest", "Nom d'origine PRESENT après dégradations ; nom remplacé ABSENT"],
         ["RealignmentTest", "Page redimensionnée relue ; page coupée UNDETERMINED"],
         ["DctEngineTest, DiplomaPdfTest", "Moteur complet ; sceau relu après passage par le PDF, taille exacte"],
         ["FailClosedVerdictPolicyTest", "Ordre des règles du verdict, AUTHENTIC seulement avec toutes les preuves"],
         ["deploy/ci/api-integration.sh", "Sur WildFly + PostgreSQL : PDF émis AUTHENTIC, puis REVOKED après révocation"]],
        [6.6, 10.8], small=True)

# =====================================================================
d.H1("Risques résiduels et suite")
d.H2("Risques résiduels")
d.table([["Menace", "Pourquoi le risque reste moyen", "Décision"],
         ["T-S1 Hameçonnage", "Un relais d'hameçonnage en temps réel peut intercepter un code TOTP", "Accepté pour le prototype ; WebAuthn (clé liée au domaine) prévu en évolution"],
         ["T-T1 Effacement des marques", "Une dégradation très forte (impression-numérisation de mauvaise qualité) peut rendre une marque illisible", "Accepté : le verdict devient « indéterminé », jamais « authentique » ; seuils mesurés au prototype"],
         ["T-T3 Collusion", "Une collusion de nombreuses copies peut brouiller une empreinte", "Accepté : limite de 30 partages ; codes de Tardos étudiés"],
         ["T-E3 Double validation", "Deux initiés complices peuvent émettre ensemble", "Accepté : alertes de volume et audit ; hors de portée d'un contrôle technique seul"],
         ["T-S5 Clé de signature", "Une clé volée avant sa rotation permet de signer des faux jusqu'à sa révocation", "Accepté : rotation planifiée, version de clé dans le sceau, procédure de révocation"]],
        [3.4, 7.0, 7.0])
d.box("pendant la phase 1, l'analyse des dépendances Java de la CI a échoué plusieurs heures car l'API de la NVD répondait HTTP 503. "
      "La chaîne de production dépend donc elle aussi de services externes. Mesures retenues : mise en cache de la base NVD dans la CI, "
      "et pluralité des sources (Dependency-Check, npm audit, Dependabot). Toute fusion malgré ce contrôle est justifiée par écrit dans la pull request.",
      "Incident observé")
d.H2("Décisions de conception à reporter dans le recueil (v1.1)")
d.table([["Décision", "Origine", "Effet sur la phase 1"],
         ["Insertion des marques par QIM, pas Δ calibré au prototype J2", "T-T1, relecture croisée", "Préciser le mécanisme dans SR-DIM-01 et SR-DIM-04"],
         ["Rotation et révocation des clés de signature d'établissement", "T-S5", "Nouvelle exigence SR-CON-06"],
         ["Nonce AES-GCM aléatoire de 96 bits, unicité testée", "T-I7", "Préciser SR-CON-04"],
         ["Reclassements en P1 issus de la vérification AHP (§ 5)", ", ".join(t["id"] for t, i, b in gaps), "Reclasser " + ", ".join(i[0] for t, i, b in gaps) + " : notes R à mettre à jour dans data.py"],
         ["Trois verdicts confirmés ; révocation = non authentique avec motif", "Relecture croisée", "Aucun changement : SR-DIM-05 inchangée"]],
        [6.6, 3.6, 7.2])
d.H2("Traçabilité et prochaines étapes")
d.L(["chaque menace T-xx devient une issue GitHub liée à son cas d'abus et à ses exigences, et ne sera close qu'avec un test d'abus (SR-TST-04) ;",
     "chapitre 3 : implémentation des contre-mesures des menaces critiques et du moteur DCT, avec le banc de robustesse ;",
     "chapitre 4 : authentification, autorisation (T-S1 à T-S3, T-E1 à T-E3) ;",
     "le modèle de menaces est revu à chaque nouvelle fonctionnalité et à chaque incident."])

d.build()
print("OK", out)
