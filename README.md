<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHNametags

*Pseudo des joueurs au-dessus de leur tête, sur plusieurs lignes : texte animé, placeholders, conditions.*

<img src="https://img.shields.io/badge/Paper-26.4-f2a900?style=for-the-badge" alt="Paper 26.4"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale%20%C2%B7%20Lobby-3aa655?style=for-the-badge" alt="SkyHand Opale · Lobby">

</div>

---

## Présentation

Pseudo des joueurs au-dessus de leur tête, sur plusieurs lignes : texte animé, placeholders, conditions.

Chaque joueur a un affichage de texte envoyé par paquets aux joueurs qui le voient (aucune entité sur le serveur, un second affichage quand des lignes animées côtoient des lignes fixes lourdes), monté sur lui : il le suit, descend quand il s'accroupit et grandit avec son attribut `scale`. Le groupe du joueur (le premier dont il a la permission) donne ses lignes, rangées en blocs qui s'empilent au-dessus de la tête ; un bloc peut dépendre de la valeur d'un placeholder (un monde, un état de combat).

Utilisé sur : **Opale · Lobby**.

## Ce que voient les joueurs

- **Invisible, spectateur ou mort** : pas de pseudo (potion, effet donné par une région, réapparition protégée), y compris pour un joueur qui arrive déjà invisible ou que l'on commence à voir pendant son invisibilité ; il revient dès la fin de l'invisibilité.
- **Joueur caché** (vanish) : seuls ceux qui le voient voient aussi son pseudo.
- **Accroupi** : texte atténué, jamais vu à travers les murs ; la posture accroupie est envoyée aux autres dès la touche (jamais en vol, en élytres, à la nage, sur une monture ni sous un plafond trop bas pour se relever).
- **Murs** : `DIMMED` atténue le pseudo derrière un mur (un rayon par paire de joueurs toutes les `check-interval` ticks, jusqu'à `max-distance`) ; un bloc au travers duquel on voit (`see-through-blocks` : verres, vitres, barrière, barreaux, glace…) n'est pas un mur ; dans les mondes de `hidden-worlds`, les blocs le cachent.
- **Rien n'est dessiné hors de l'écran** : chaque pseudo donne sa taille au jeu, qui saute ceux qui sont derrière le joueur.
- **Pseudo simple** pour un joueur qui a réduit ses effets visuels (`/shnametags simple on <joueur>`) : texte fixe et sans ombre, lignes choisies retirées, rien au-delà de 24 blocs ni derrière un mur (section `simple` de `config.yml`).
- **Son propre pseudo** (vue à la troisième personne) : choix de chaque joueur, gardé sur lui (`/shnametags showown`, par exemple depuis un menu de réglages). Il revient tout seul après une mort ou un changement de monde, même quand un plugin en retire l'écran de chargement. Un joueur Bedrock ne le voit pas tant qu'il ne l'a pas demandé (`visibility.show-own-bedrock`) : son jeu le dessine aussi en première personne, en grand, dès qu'il lève la tête.
- **Clients 1.19.4 à 1.20.1** : leur jeu assoit plus bas ce qui est monté sur un joueur ; le pseudo y est relevé d'autant, à la même hauteur au-dessus de la tête que sur les clients récents.

## Pseudo vanilla et liste des joueurs

SHNametags n'envoie aucune équipe : le pseudo vanilla au-dessus de la tête est caché par le plugin de la liste des joueurs, avec ses propres équipes (option `invisible-nametags: true` de [SHTab](https://github.com/CryLegende/SHTab)). Un seul plugin décide ainsi de la visibilité du pseudo vanilla, quel que soit l'ordre de démarrage.

## Performance

- Le passage de chaque joueur (placeholders, groupe, état) tourne sur son propre fil, toutes les `refresh.interval` ticks, et seulement si quelqu'un voit son pseudo ; il s'espace avec la distance du joueur le plus proche (`refresh.distance`).
- Un texte n'est mis en forme qu'une fois pour tous les pseudos (les images d'un titre animé et les phases d'un dégradé reviennent sans cesse). Le groupe du joueur (ses permissions) est relu toutes les `refresh.group` ticks, 100 par défaut ; chaque placeholder peut avoir sa propre cadence (`refresh.placeholder-intervals`), à allonger pour ceux qui coûtent cher et changent peu (rang de l'île).
- **Texte au plus court, rendu identique.** Les 16 couleurs et les styles du jeu passent en codes `§` dans le texte même ; seule une couleur hexadécimale (un dégradé) ouvre un composant. Les morceaux de même rendu sont fusionnés et le blanc par défaut n'est pas écrit. Le texte est écrit une fois en NBT : les mêmes octets partent à chaque joueur qui le voit.
- **Un second affichage seulement quand il paie.** Des lignes qui bougent (dégradé, titre animé, vie en combat) à côté de lignes fixes assez lourdes (`network.split-min-bytes`, un titre fixe en dégradé par exemple) : les lignes fixes passent dans un second affichage, à la même place au pixel près, et chaque image de l'animation ne renvoie plus que les lignes qui bougent.
- Un client ne reçoit que les entrées qui ont changé pour lui, rien quand le texte est le même. De loin, le texte animé devient immobile (`refresh.animation-lod`).
- **Un envoi par joueur et par tick.** Les mises à jour du fil principal pour un même joueur (tous pseudos confondus) partent ensemble à la fin du tick ; la touche d'accroupissement et les paquets du serveur partent tout de suite.
- **Petites connexions** : plafond d'octets de texte par joueur et par seconde (`network.max-bytes-per-second`). Au-delà, une animation saute des images chez ce joueur seulement ; le dernier texte part toujours.
- Les murs sont regardés sur le fil principal (jamais pendant le passage des mondes), un rayon par paire de joueurs, un second au travers des blocs transparents quand un bloc arrête le premier, `max-rays-per-tick` au plus par tick : dans une foule, chacun attend son tour, le plus en retard d'abord.

Mesures sur un serveur d'essai, 30 joueurs serrés dont 10 au pseudo en dégradé animé, chez un joueur qui les voit tous (compression du proxy refaite paquet par paquet comme Velocity) :

| Par joueur qui regarde | Mesure |
|---|---|
| Paquets par seconde | 102,6 |
| Octets reçus par seconde | 15,1 Ko |
| Après la compression du proxy | 9,9 Ko |
| Processeur du serveur d'essai (110 ms/s sans pseudos) | 227 ms/s |
| Temps d'un passage de joueur (fil principal) | 9,5 µs |

Un titre fixe en dégradé au-dessus de chaque pseudo n'ajoute rien une fois affiché. Un pseudo animé envoie 10 images par seconde ; un pseudo à deux affichages qui s'accroupit met à jour ses deux affichages. À 200 joueurs, les passages coûtent environ 1 ms par tick au fil principal, et les murs 1 à 2 ms au plus (1 000 rayons de 1,1 µs à découvert, 2,1 µs quand un bloc sépare les joueurs), même tous réunis au même endroit.

## Dépendances

- Obligatoire : `packetevents`
- Optionnelles : `PlaceholderAPI` (placeholders des lignes, `%shnametags_showown%`, `%shnametags_zone_combat%`), `WorldGuard` (régions de combat), `ViaVersion` (version des anciens clients)

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shnametags reload` | — | Relit `config.yml` et `messages.yml`. Un fichier illisible ne change rien : le message donne le fichier et l'erreur. | `shnametags.admin.reload` |
| `/shnametags showown <joueur> <true\|false>` | — | Le joueur voit son propre pseudo ou non (choix gardé sur lui). Depuis la console, rien n'est répondu (menus). | `shnametags.admin.showown` |
| `/shnametags simple <on\|off> <joueur>` | — | Le joueur voit des pseudos simples ou complets (choix gardé sur lui). | `shnametags.admin.simple` |
| `/shnametags debug [joueur]` | — | Coût du plugin depuis la lecture précédente (µs par passage, paquets et octets de texte par seconde, textes retenus par le plafond) ; avec un joueur : groupe, état, lignes et leur poids en octets, joueurs qui voient son pseudo. | `shnametags.admin.debug` |

`/shnametags` marche aussi depuis la console. Sans argument, il rappelle les sous-commandes que l'on a le droit d'utiliser.

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shnametags.admin` | Toute l'administration (parent des trois suivantes). | `op` |
| `shnametags.admin.reload` | `/shnametags reload`. | `op` |
| `shnametags.admin.showown` | `/shnametags showown`. | `op` |
| `shnametags.admin.simple` | `/shnametags simple`. | `op` |
| `shnametags.admin.debug` | `/shnametags debug`. | `op` |

Le groupe d'un joueur se choisit par les permissions écrites dans `groups.<groupe>.permission` (le premier groupe de la liste dont il a la permission ; aucun : le dernier). Elles ne sont pas déclarées par le plugin : un op les a toutes.

## Placeholders

| Placeholder | Donne |
|---|---|
| `%shnametags_showown%` | `true` si le joueur voit son propre pseudo, `false` sinon. |
| `%shnametags_zone_combat%` | `oui` dans un monde de `combat.worlds` ou dans une région WorldGuard où le PvP est autorisé (`combat.pvp-regions`), `non` ailleurs. Sert à montrer les cœurs seulement là où ils servent. |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHNametags/
├── <a href="src/main/resources/config.yml">config.yml</a>     groupes, lignes, rendu, visibilité, cadences
└── <a href="src/main/resources/messages.yml">messages.yml</a>   messages du plugin
</pre>

Les lignes mélangent codes `&` et balises MiniMessage ; `{phase}` fait tourner un dégradé (`<gradient:red:gold:{phase}>`). La section `network` règle le plafond d'octets par joueur et le second affichage. Les nouvelles options d'une version arrivent seules dans le fichier du serveur. `refresh.interval` relance le passage de chaque joueur au rechargement ; tout le reste s'applique tout de suite.

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le pom parent et les classes communes viennent de [SHSocle](https://github.com/CryLegende/SHSocle) : `mvn install` dans son dossier avant la première compilation.

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
