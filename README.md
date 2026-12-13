<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHNametags

*Pseudo des joueurs au-dessus de leur tête, sur plusieurs lignes : texte animé, placeholders, conditions.*

<img src="https://img.shields.io/badge/Paper-26.3-f2a900?style=for-the-badge" alt="Paper 26.3"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale%20%C2%B7%20Lobby-3aa655?style=for-the-badge" alt="SkyHand Opale · Lobby">

</div>

---

## Présentation

Pseudo des joueurs au-dessus de leur tête, sur plusieurs lignes : texte animé, placeholders, conditions.

Chaque joueur a un affichage de texte envoyé par paquets aux joueurs qui le voient (aucune entité sur le serveur), monté sur lui : il le suit, descend quand il s'accroupit et grandit avec son attribut `scale`. Le groupe du joueur (le premier dont il a la permission) donne ses lignes, rangées en blocs qui s'empilent au-dessus de la tête ; un bloc peut dépendre de la valeur d'un placeholder (un monde, un état de combat).

Utilisé sur : **Opale · Lobby**.

## Ce que voient les joueurs

- **Invisible, spectateur ou mort** : pas de pseudo (potion, effet donné par une région, réapparition protégée), y compris pour un joueur qui arrive déjà invisible ou que l'on commence à voir pendant son invisibilité ; il revient dès la fin de l'invisibilité.
- **Joueur caché** (vanish) : seuls ceux qui le voient voient aussi son pseudo.
- **Accroupi** : texte atténué, jamais vu à travers les murs ; la posture accroupie est envoyée aux autres dès la touche (jamais en vol, en élytres, à la nage, sur une monture ni sous un plafond trop bas pour se relever).
- **Murs** : `DIMMED` atténue le pseudo derrière un mur (un rayon par paire de joueurs toutes les `check-interval` ticks, jusqu'à `max-distance`) ; dans les mondes de `hidden-worlds`, les blocs le cachent.
- **Son propre pseudo** (vue à la troisième personne) : choix de chaque joueur, gardé sur lui (`/shnametags showown`, par exemple depuis un menu de réglages).

## Pseudo vanilla et liste des joueurs

SHNametags n'envoie aucune équipe : le pseudo vanilla au-dessus de la tête est caché par le plugin de la liste des joueurs, avec ses propres équipes (option `invisible-nametags: true` de [SHTab](https://github.com/CryLegende/SHTab)). Un seul plugin décide ainsi de la visibilité du pseudo vanilla, quel que soit l'ordre de démarrage.

## Performance

- Le passage de chaque joueur (placeholders, groupe, état) tourne sur son propre fil, toutes les `refresh.interval` ticks, et seulement si quelqu'un voit son pseudo ; il s'espace avec la distance du joueur le plus proche (`refresh.distance`).
- Un seul affichage par joueur, toutes lignes comprises ; un client ne reçoit que ce qui a changé pour lui. De loin, le texte animé devient immobile (`refresh.animation-lod`).
- Chaque placeholder a sa durée de vie (`refresh.placeholders`, `placeholder-intervals`) ; une ligne inchangée n'est pas remise en forme.
- Les murs sont regardés sur le fil principal (jamais pendant le passage des mondes), un rayon par paire de joueurs.

## Dépendances

- Obligatoire : `packetevents`
- Optionnelle : `PlaceholderAPI` (placeholders des lignes et `%shnametags_showown%`)

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shnametags reload` | — | Relit `config.yml` et `messages.yml`. Un fichier illisible ne change rien : le message donne le fichier et l'erreur. | `shnametags.admin.reload` |
| `/shnametags showown <joueur> <true\|false>` | — | Le joueur voit son propre pseudo ou non (choix gardé sur lui). Depuis la console, rien n'est répondu (menus). | `shnametags.admin.showown` |
| `/shnametags debug [joueur]` | — | Coût du plugin depuis la lecture précédente ; avec un joueur : groupe, état, lignes et joueurs qui voient son pseudo. | `shnametags.admin.debug` |

`/shnametags` marche aussi depuis la console. Sans argument, il rappelle les sous-commandes que l'on a le droit d'utiliser.

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shnametags.admin` | Toute l'administration (parent des trois suivantes). | `op` |
| `shnametags.admin.reload` | `/shnametags reload`. | `op` |
| `shnametags.admin.showown` | `/shnametags showown`. | `op` |
| `shnametags.admin.debug` | `/shnametags debug`. | `op` |

Le groupe d'un joueur se choisit par les permissions écrites dans `groups.<groupe>.permission` (le premier groupe de la liste dont il a la permission ; aucun : le dernier). Elles ne sont pas déclarées par le plugin : un op les a toutes.

## Placeholders

| Placeholder | Donne |
|---|---|
| `%shnametags_showown%` | `true` si le joueur voit son propre pseudo, `false` sinon. |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHNametags/
├── <a href="src/main/resources/config.yml">config.yml</a>     groupes, lignes, rendu, visibilité, cadences
└── <a href="src/main/resources/messages.yml">messages.yml</a>   messages du plugin
</pre>

Les lignes mélangent codes `&` et balises MiniMessage ; `{phase}` fait tourner un dégradé (`<gradient:red:gold:{phase}>`). Les nouvelles options d'une version arrivent seules dans le fichier du serveur. `refresh.interval` relance le passage de chaque joueur au rechargement ; tout le reste s'applique tout de suite.

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
