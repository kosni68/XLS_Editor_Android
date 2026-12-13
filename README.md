# Éditeur XLS

Application Android pour lire et modifier des classeurs Excel `.xls` (Excel 97-2003) et
`.xlsx`, sans connexion, sans publicité et sans compte : les fichiers ne quittent pas
le téléphone.

## Fonctionnalités

- **Ouvrir** un classeur depuis le sélecteur de fichiers Android, depuis un gestionnaire
  de fichiers ou une pièce jointe (« Ouvrir avec », « Partager »), ou depuis la liste des
  fichiers récents. Formats reconnus d'après le contenu : `.xls`, `.xlsx`, `.xlsm`
  (les macros sont conservées, pas exécutées) et `.xltx`.
- **Fichiers protégés par mot de passe** (`.xls` et `.xlsx`) : le mot de passe est
  demandé à l'ouverture, et le fichier est enregistré chiffré avec le même mot de passe.
- **Affichage fidèle** : largeurs de colonnes et hauteurs de lignes, cellules fusionnées,
  couleurs de fond et de texte (palette, thèmes et teintes), gras, italique, souligné,
  barré, alignements, retour à la ligne, bordures, formats de nombre (monétaire,
  pourcentage, dates, conditions et sections comme dans Excel), texte qui déborde sur
  les cellules vides voisines. Grille dessinée à la demande : seules les cellules
  visibles comptent, même sur un million de lignes.
- **Saisie à la française** : `12,5`, `1 234,56`, `15 %`, `12,50 €`, `31/12/2026`,
  `14:30`, `VRAI`/`FAUX`, un `'` initial pour forcer du texte. Les formules s'écrivent
  avec les noms français et le point-virgule (`=SOMME(A1:A5;B2)`, `=SI(…)`,
  `=RECHERCHEV(…)`) ou en anglais ; elles sont recalculées après chaque modification.
- **Mise en forme** de la sélection : gras, italique, souligné, barré, alignement, retour
  à la ligne, couleur de fond et de texte, format de nombre, effacement de la mise en
  forme.
- **Édition** : copier, couper, coller (formules recalées comme dans Excel, échange avec
  les autres applications au format tableur), effacer le contenu, annuler et rétablir
  (200 étapes), insertion et suppression de lignes et de colonnes.
- **Feuilles** : ajout, renommage, déplacement, suppression.
- **Navigation** : défilement avec inertie, zoom à deux doigts (double appui sur le coin
  pour revenir à 100 %), sélection par appui long puis glissement ou avec la poignée,
  en-têtes de lignes et de colonnes, « Aller à la cellule », recherche dans la feuille.
  Clavier physique : flèches, Entrée, Tab, Suppr, F2, Ctrl+C/X/V/Z/Y/S/F/A/B/I/U.
- **Enregistrer**, **Enregistrer sous** (`.xls` ou `.xlsx` selon le classeur) et
  **exporter la feuille en CSV** (UTF-8, séparateur `;` en français).

## Installation

1. Sur le téléphone, ouvrez la page
   [Releases](https://github.com/kosni68/XLS_Editor_Android/releases) et téléchargez le
   fichier `editeur-xls-vX.Y.Z.apk` de la dernière version.
2. Ouvrez-le ; Android demande d'autoriser l'installation depuis le navigateur ou le
   gestionnaire de fichiers.

Android 8.0 ou plus récent. Les versions suivantes s'installent par-dessus la
précédente (même clé de signature).

## Autorisations

Aucune. Les fichiers sont ouverts et enregistrés par le sélecteur de documents
d'Android, qui donne accès au seul fichier choisi ; l'application n'a pas accès à
Internet.

## Limites

- Les formules s'affichent dans la barre de formule avec la syntaxe anglaise d'Excel
  (`=SUM(A1:A5,B2)`), même si elles ont été saisies en français.
- Les graphiques, images, commentaires, mises en forme conditionnelles et validations
  de données ne sont pas affichés (Apache POI les conserve en principe à
  l'enregistrement, mais vérifiez un classeur important avant de l'écraser).
- Les formats `.xlsb`, `.ods`, « Open XML strict » et les classeurs antérieurs à
  Excel 97 ne sont pas pris en charge (un message l'indique à l'ouverture).
- Les gros classeurs `.xlsx` demandent beaucoup de mémoire (plusieurs centaines de Mo
  pour un fichier de 10 Mo) : sur un appareil modeste, l'ouverture peut échouer avec
  un message explicite.
- L'insertion et la suppression de lignes, de colonnes ou de feuilles ne s'annulent pas
  (une confirmation est demandée avant toute suppression).
- Mettre en forme des colonnes entières ne touche que les cellules déjà remplies.

## Compilation

Prérequis : JDK 21 et le SDK Android (le chemin du SDK dans `local.properties` ou la
variable `ANDROID_HOME`).

```sh
./gradlew :core:test                # tests du moteur (JVM, avec un chargeur de classes « Android »)
./gradlew :app:testDebugUnitTest    # tests de l'application (Robolectric) et captures d'écran
./gradlew :app:assembleDebug        # APK : app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:lintDebug
./gradlew :app:connectedDebugAndroidTest   # sur un appareil ou un émulateur
```

Les captures d'écran produites par les tests sont dans `app/build/screenshots/`.

## Organisation

| Dossier | Contenu |
| --- | --- |
| `core/` | Moteur Kotlin/JVM au-dessus d'Apache POI : ouverture (formats, chiffrement), instantanés immuables des feuilles, formats de nombre, styles, saisie et formules en français, historique, presse-papiers, enregistrement. |
| `app/` | Application Android (Jetpack Compose, Material 3) : grille dessinée sur un `Canvas`, barre de formule, outils de mise en forme, onglets. |
| `.github/workflows/` | CI (tests, lint, APK, tests sur émulateurs) et publication des versions. |

Apache POI n'est pas conçu pour Android : le moteur évite les classes de POI qui
dépendent de `java.awt`, et l'application embarque l'API StAX qu'Android ne fournit
pas. Un même scénario (édition, enregistrement, réouverture, chiffrement des deux
formats) tourne sur la JVM avec un chargeur de classes privé des API absentes
d'Android, et sur de vrais émulateurs Android dans la CI.

## Publier une version

1. Mettre à jour `versionCode` et `versionName` dans `app/build.gradle.kts`.
2. Pousser une étiquette `vX.Y.Z` égale à `versionName` : le workflow **Publication**
   compile, signe l'APK et crée la version dans les Releases.

La signature utilise les secrets du dépôt `SIGNING_KEYSTORE_BASE64`,
`SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` et `SIGNING_KEY_PASSWORD`.

## Composants libres

Apache POI, XMLBeans, Commons et Log4j API (Apache License 2.0), curvesapi (BSD),
StAX API (CDDL 1.0 / GPL v2 avec exception Classpath), AndroidX et Jetpack Compose
(Apache License 2.0).
