# Contrat des routes du moteur (lot B) — v5.3 du 08/12/2026

Validé par OUATTARA (front, lot A) et YEO (moteur et routes, lot B). Toute modification passe par une PR relue par l'autre.

## Règles communes
- Erreurs : `application/problem+json` générique (C2), jamais de détail interne.
- `503` + `Retry-After` si le moteur est occupé (tâche 27) ; `429` si une limite de débit est dépassée.
- CORS : origines `https://www.eburseal.me` et `https://eburseal.me` (règle de la tâche 17) ; en-têtes exposés : `Location`, `Diploma-Id`, `Copy-Id`, sur **toutes** les réponses, erreurs comprises (le filtre ne dépend que de l'origine, pas du code : le `Diploma-Id` du `409` doublon est donc lisible par le front).
- `holderId` (matricule) n'est **jamais stocké ni journalisé** : le serveur calcule
  `holderRef = HMAC-SHA256(clé plateforme, établissement || matricule normalisé)`
  (normalisation : Unicode NFKC, suppression des espaces, majuscules ; les tirets et autres
  caractères sont conservés, car les retirer rendrait identiques deux matricules différents,
  par exemple AB-12 et A-B12).
- Le **nom** du titulaire n'est **jamais stocké, journalisé ni signé** : il est seulement imprimé sur la page.
- Empreinte (`Copy-Id`) : 64 bits aléatoires, 16 caractères hexadécimaux (SR-DIM-06).
- Le diplôme scellé est un PDF reconstruit d'une page, image JPEG qualité 95 (≈ 2,5–3 Mo) : modèle de l'établissement (tâche 21) + fond de sécurité clair identique pour tous + QR code posé **avant** le scellement.

## 1. Émettre — `POST /api/diplomas` (ISSUER ; établissement = celui du jeton)
Requête `application/json` (plus de fichier par diplôme : la plateforme remplit le **modèle** de l'établissement, tâche 21) :
```json
{"name":"Awa Koné","title":"Licence en Informatique","mention":"Très bien","year":2026,"issuedOn":"2026-07-15","holderId":"ETU-2026-0001"}
```
Seul `mention` est facultatif.
- `year` : année de la promotion, entier de 1950 à 2100. C'est elle qui est signée, pas l'année de `issuedOn` (une promotion peut être délivrée l'année suivante).
- `issuedOn` : date ISO `AAAA-MM-JJ`, imprimée seulement.
- `holderId` : obligatoire (sans lui, pas de `holderRef` : ni diplôme signé, ni recherche par matricule, ni détection des doublons) ; 1 à 64 caractères après normalisation.
- `name`, `title`, `mention` : mêmes règles que `DiplomaText` (tâche 21) ; `400` si un caractère ne peut pas être dessiné par la police, ou si le texte est trop long même réduit. `title` doit en plus respecter la règle du diplôme signé (lettres, chiffres, espace et `. , ' ( ) -`, 120 caractères au plus).
Le serveur : compose la page (modèle + fond de sécurité), pose le QR code, scelle (sceau, filigrane, empreinte), renvoie le PDF.

Réponse `201`, `application/pdf` (le diplôme scellé), en-têtes `Location: /api/diplomas/{diplomaId}`, `Diploma-Id`, `Copy-Id`.
Erreurs : `400` (champ refusé), `403` (pas d'établissement dans le jeton, ou établissement suspendu), `503`, et deux cas de `409` :
- **sans** en-tête `Diploma-Id` : l'établissement n'a pas encore de modèle, **ou pas encore de clé de signature** (créée par l'administrateur de la plateforme, tâche 16) : l'émission se met en pause ;
- **avec** l'en-tête `Diploma-Id` (identifiant du diplôme déjà émis) : même titulaire, même intitulé et même année déjà émis **dans cet établissement** ; demander une nouvelle copie (section 2). Aucune fuite : seul l'établissement de l'émetteur est concerné.

## 2. Nouvelle copie — `POST /api/diplomas/{id}/copies` (ISSUER du même établissement, sans corps)
Réponse `201`, `application/pdf` : même diplôme, **nouvelle empreinte** ; en-têtes `Copy-Id`, `Location`.
Le serveur garde la page scellée sans empreinte, **chiffrée**, jamais servie (SR-DIM-07).
Erreurs : `404` (inconnu **ou** autre établissement, même réponse), `409` (diplôme révoqué).

## 3. Liste — `GET /api/diplomas?page=0&size=20&state=...&q=...` (ISSUER ou INSTITUTION_ADMIN ; son établissement seulement)
INSTITUTION_ADMIN y a accès **en lecture seule** ; nouvelle copie (2), relecture (4) et révocation (5) restent réservées à ISSUER (`403` sinon).
- `state` (facultatif) : `valid` (non révoqués) ou `revoked` ; absent : tous. Autre valeur : `400`.
- `q` (facultatif, 1 à 64 caractères) : le résultat est la **réunion** de trois recherches, parce qu'une même saisie peut être plusieurs choses (un matricule `20260001` est aussi 8 caractères hexadécimaux) :
  - intitulé contenant `q` (sans tenir compte de la casse) ;
  - matricule exact (le serveur compare le HMAC du matricule saisi, normalisé comme à l'émission) ;
  - référence : si `q`, mis en minuscules, a la forme `[0-9a-f-]{8,36}`, diplômes dont le `diplomaId` **commence** par `q` (c'est ce qu'affichent le rapport d'émission et l'écran).
- `total` : nombre de diplômes après filtres (`state`, `q`) ; `counts` : toujours ceux de l'établissement entier.
```json
{"items":[{"diplomaId":"…","title":"Licence","year":2026,"issuedAt":"…","revokedAt":null,"copies":3}],
 "page":0,"size":20,"total":137,
 "counts":{"issued":137,"valid":131,"revoked":6}}
```
`size` ≤ 100, tri par `issuedAt` décroissant.

## 4. Relire — `GET /api/diplomas/{id}` (ISSUER du même établissement)
Un élément de la liste, plus `holderRef`. `404` sinon.

## 5. Révoquer — `POST /api/diplomas/{id}/revocation` (ISSUER du même établissement, sans corps)
`204` (déjà révoqué : `204`, idempotent) ; `404` (inconnu **ou** autre établissement).
Date enregistrée (`revoked_at`), historique Envers, révocation définitive (trigger).

## 6. Vérifier une image — `POST /api/verify` (public)
Requête `multipart/form-data`, `file` : JPEG, PNG ou PDF, ≤ 10 Mo.
(Le `POST /api/verify` JSON existant reste, distingué par le `Content-Type`.)
```json
{"verdict":"AUTHENTIC|FORGED|REVOKED|UNDETERMINED",
 "diploma":{"institution":"SUP'COM","title":"Licence","year":2026,"issuedAt":"…"},
 "revokedAt":"…"}
```
`diploma` : seulement si `AUTHENTIC` ou `REVOKED` ; `revokedAt` : seulement si `REVOKED`.
Jamais : le destinataire de la copie (SR-DIM-08), un score ni un détail de corrélation (SR-DIM-09).

## 7. Fiche publique du QR — `GET /api/registry/{id}` (public, lot A, #73)
`200 {"institution":"SUP'COM","title":"Licence","year":2026,"state":"VALID|REVOKED"}` ; `404` sinon.
Jamais le `holderRef` ; limitée en débit. Le QR mène à `https://www.eburseal.me/d/{id}` : il **guide** seulement, le verdict reste celui de la photo (un QR se recopie).

## Ordre de livraison (lot B)
Sceau (3) + verdict (7) → routes 9, 10, 11 → filigrane (2) → réalignement (6) → empreinte (4).
