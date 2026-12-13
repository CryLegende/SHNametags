package org.Cry_Legende.sHNametags.tag;

import com.github.retrooper.packetevents.protocol.player.User;
import net.kyori.adventure.text.Component;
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
    final User user;
    final Player player;
    final boolean self;
    /** Une mise à jour attend son tour dans le fil réseau du joueur : inutile d'en demander une autre. */
    final AtomicBoolean pending = new AtomicBoolean();

    /** Vu de loin : texte immobile (choisi par le passage du porteur). */
    volatile boolean far;
    /** Un mur entre lui et le porteur (passage des murs, fil principal). */
    volatile boolean obscured;

    // Ce que le client a reçu
    boolean spawned;
    Component text;
    byte opacity;
    boolean seeThrough;
    float scale;
    float translation;
    int render = -1;
    /** Passagers du porteur chez ce client, sans notre affichage (dernière liste vue passer). */
    int[] base = NONE;

    Viewer(UUID id, User user, Player player, boolean self) {
        this.id = id;
        this.user = user;
        this.player = player;
        this.self = self;
    }
}
