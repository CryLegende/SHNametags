package org.Cry_Legende.sHNametags.tag;

import org.Cry_Legende.sHNametags.text.Wire;
import org.bukkit.entity.Player;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Un joueur dont le client a le porteur d'un pseudo (ou le porteur lui-même, {@link #self}). Ce qui a été envoyé à ce
 * client n'est lu et écrit que sous le verrou du {@link Nametag}, dans le fil réseau de ce joueur.
 */
final class Viewer {

    static final int[] NONE = new int[0];

    final UUID id;
    final Link link;
    final Player player;
    final boolean self;
    final Nametag tag;
    /** Une mise à jour attend son tour dans la file du joueur : inutile d'en demander une autre. */
    final AtomicBoolean pending = new AtomicBoolean();

    /** Vu de loin : texte immobile (choisi par le passage du porteur). */
    volatile boolean far;
    /** Effets réduits ({@link Link#simple}) et trop loin : il ne reçoit rien. */
    volatile boolean cut;
    /** Un mur entre lui et le porteur (passage des murs, fil principal). */
    volatile boolean obscured;

    /** Affichage principal (toujours là quand le pseudo se montre) et second affichage (lignes qui bougent). */
    final Sent main = new Sent();
    final Sent extra = new Sent();
    /** Passagers du porteur chez ce client, sans nos affichages (dernière liste vue passer). */
    int[] base = NONE;
    /** Texte retenu par le plafond d'octets du joueur : repart au créneau suivant (fil réseau du joueur). */
    boolean held;

    Viewer(UUID id, Link link, Player player, boolean self, Nametag tag) {
        this.id = id;
        this.link = link;
        this.player = player;
        this.self = self;
        this.tag = tag;
    }

    /** Ce qu'un affichage a reçu chez ce client. */
    static final class Sent {
        boolean spawned;
        Wire.Text text;
        byte opacity;
        boolean seeThrough;
        boolean shadow;
        float scale;
        float translation;
        /** Taille donnée à son jeu, en blocs. */
        float width;
        float height;
        int render = -1;

        void reset() {
            spawned = false;
            text = null;
            render = -1;
        }
    }
}
