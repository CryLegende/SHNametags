package org.Cry_Legende.sHNametags.tag;

import com.github.retrooper.packetevents.netty.channel.ChannelHelper;
import com.github.retrooper.packetevents.protocol.player.User;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Connexion d'un joueur qui voit des pseudos : les mises à jour qui lui sont destinées (tous porteurs confondus)
 * attendent dans une file et partent ensemble dans son fil réseau, en un seul envoi. Celles du fil principal partent à
 * la fin du tick (un passage par porteur, puis un envoi par joueur qui regarde) ; les autres tout de suite.
 * <p>
 * Plafond d'octets ({@code network.max-bytes-per-second}) : un seau qui se remplit au fil du temps. Un texte qui ne
 * passe plus attend, et c'est le dernier texte du moment qui part au créneau suivant : rien n'est perdu, les images
 * intermédiaires d'une animation sont sautées. Le seau n'est lu et écrit que dans le fil réseau du joueur.
 */
final class Link {

    final UUID id;
    /** Connexion vue par PacketEvents (peut arriver après le joueur : prise au premier paquet qui la donne). */
    volatile User user;
    /** Blocs à ajouter à la hauteur des pseudos chez ce client ({@link Tags#seat}). */
    final float seat;
    /** Ce joueur a réduit ses effets visuels : pseudos simples, fixes, et seulement de près. */
    volatile boolean simple;
    private final Tags tags;
    private final ConcurrentLinkedQueue<Viewer> queue = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean scheduled = new AtomicBoolean();
    /** Dans la liste de fin de tick. */
    final AtomicBoolean listed = new AtomicBoolean();
    /** Dans la liste des reprises (textes retenus). */
    final AtomicBoolean retryListed = new AtomicBoolean();

    // Fil réseau du joueur seulement
    private double tokens = Double.NaN;
    private long refilled;
    private final ArrayDeque<Viewer> held = new ArrayDeque<>();
    private boolean retryDue;

    Link(UUID id, User user, float seat, Tags tags) {
        this.id = id;
        this.user = user;
        this.seat = seat;
        this.tags = tags;
    }

    /** Mise à jour demandée pour ce client (fil quelconque). */
    void request(Viewer v, boolean now) {
        if (!v.pending.compareAndSet(false, true)) {
            return;
        }
        queue.offer(v);
        if (now) {
            schedule();
        } else if (listed.compareAndSet(false, true)) {
            tags.endOfTick(this);
        }
    }

    /**
     * Un passage dans le fil réseau du joueur, s'il n'y en a pas déjà un d'attendu. Connexion pas encore connue : la file
     * attend la demande suivante.
     */
    void schedule() {
        if (scheduled.compareAndSet(false, true) && !run(this::drain)) {
            scheduled.set(false);
        }
    }

    /** Textes retenus à renvoyer (créneau suivant). */
    void retry() {
        run(() -> {
            retryDue = true;
            drain();
        });
    }

    /** Dans le fil réseau du joueur (les envois à un client s'y suivent dans l'ordre) ; faux si sa connexion manque. */
    boolean run(Runnable r) {
        try {
            User u = user;
            Object channel = u == null ? null : u.getChannel();
            if (channel != null) {
                ChannelHelper.runInEventLoop(channel, r);
                return true;
            }
        } catch (RuntimeException ignored) {
            // connexion fermée
        }
        return false;
    }

    private void drain() {
        scheduled.set(false);
        User u = user;
        boolean wrote = false;
        if (retryDue) {
            retryDue = false;
            List<Viewer> again = new ArrayList<>(held);
            held.clear();
            for (Viewer v : again) {
                v.held = false;
                wrote |= v.tag.syncNow(v, false);
            }
        }
        Viewer v;
        while ((v = queue.poll()) != null) {
            v.pending.set(false);
            wrote |= v.tag.syncNow(v, false);
        }
        if (wrote) {
            Packets.flush(u);
        }
        if (!held.isEmpty() && retryListed.compareAndSet(false, true)) {
            tags.retryLater(this);
        }
    }

    /**
     * Un texte de {@code bytes} octets peut-il partir maintenant ? Le seau garde au plus une demi-seconde de débit ;
     * un texte passe tant que le seau n'est pas à découvert (il peut le mettre à découvert : un gros texte part quand
     * même, puis les suivants attendent).
     */
    boolean allow(int bytes, int perSecond) {
        if (perSecond <= 0) {
            return true;
        }
        long now = System.nanoTime();
        double cap = perSecond / 2.0;
        if (Double.isNaN(tokens)) {
            tokens = cap;
        } else {
            tokens = Math.min(cap, tokens + perSecond * ((now - refilled) / 1e9));
        }
        refilled = now;
        if (tokens < 0) {
            return false;
        }
        tokens -= bytes;
        return true;
    }

    /** Dépense sans condition (apparitions : jamais retenues). */
    void spend(int bytes) {
        if (!Double.isNaN(tokens)) {
            tokens -= bytes;
        }
    }

    void hold(Viewer v) {
        if (!v.held) {
            v.held = true;
            held.add(v);
        }
    }
}
