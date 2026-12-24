package org.Cry_Legende.sHNametags.tag;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.User;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.Cry_Legende.sHNametags.config.Settings;
import org.Cry_Legende.socle.ViaSupport;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

/**
 * Tous les pseudos : par joueur et par identifiant d'entité (les paquets ne connaissent que lui), le passage de chaque
 * porteur sur son fil, et le passage du fil principal (murs, rattrapage des joueurs qui voient).
 */
public final class Tags {

    /** Premier protocole (1.20.2) où un passager est assis au sommet de la tête. */
    private static final int SEAT_ON_TOP = 764;

    private final Plugin plugin;
    private final BiFunction<Player, String, String> papi;
    final Stats stats = new Stats();
    private final Map<UUID, Nametag> byOwner = new ConcurrentHashMap<>();
    private final Map<Integer, Nametag> byEntity = new ConcurrentHashMap<>();
    private final Map<UUID, Player> players = new ConcurrentHashMap<>();
    /** Connexion de chaque joueur en ligne : sa file d'envois et son plafond d'octets. */
    private final Map<UUID, Link> links = new ConcurrentHashMap<>();
    /** Joueurs qui ont des mises à jour du fil principal : envoyées à la fin du tick. */
    private final ConcurrentLinkedQueue<Link> endOfTick = new ConcurrentLinkedQueue<>();
    /** Joueurs qui ont des textes retenus par leur plafond : renvoyés à la fin du tick suivant. */
    private final ConcurrentLinkedQueue<Link> retries = new ConcurrentLinkedQueue<>();
    private final Map<UUID, ScheduledTask> tasks = new ConcurrentHashMap<>();
    /** Monde du client de chaque joueur (paquets de connexion et de réapparition). */
    private final Map<UUID, String> clientWorlds = new ConcurrentHashMap<>();
    private final Map<Long, Long> sight = new HashMap<>();
    private final AtomicInteger slots = new AtomicInteger();
    private volatile Compiled compiled;
    private int renders;

    public Tags(Plugin plugin, Settings settings, BiFunction<Player, String, String> papi) {
        this.plugin = plugin;
        this.papi = papi;
        this.compiled = Compiled.of(settings, ++renders);
    }

    Compiled compiled() {
        return compiled;
    }

    public Settings settings() {
        return compiled.settings();
    }

    BiFunction<Player, String, String> papi() {
        return papi;
    }

    public Stats stats() {
        return stats;
    }

    long now() {
        return Bukkit.getCurrentTick();
    }

    /** Nouveaux réglages : tout est relu et renvoyé ; un autre intervalle relance les passages. */
    public void apply(Settings settings) {
        int oldInterval = compiled.settings().interval;
        compiled = Compiled.of(settings, ++renders);
        for (Nametag t : byOwner.values()) {
            t.forget();
            t.syncAll();
            if (settings.interval != oldInterval) {
                schedule(t);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ joueurs

    /** Arrivée d'un joueur (fil du joueur) : son pseudo, son passage, et ce qu'il voit déjà. */
    public Nametag join(Player player, boolean showOwn) {
        players.put(player.getUniqueId(), player);
        Nametag old = byOwner.remove(player.getUniqueId());
        if (old != null) {
            old.removeAll();
            byEntity.remove(old.entityId, old);
        }
        int id = SpigotReflectionUtil.generateEntityId();
        Nametag tag = new Nametag(this, player, id, slots.getAndIncrement(), showOwn, link(player.getUniqueId(), user(player)));
        byOwner.put(tag.ownerId, tag);
        byEntity.put(tag.entityId, tag);
        schedule(tag);
        Bukkit.getScheduler().runTask(plugin, () -> backfill(tag));
        return tag;
    }

    /** Départ d'un joueur : son pseudo disparaît chez les autres, il ne voit plus rien. */
    public void quit(UUID id) {
        players.remove(id);
        clientWorlds.remove(id);
        links.remove(id);
        ScheduledTask task = tasks.remove(id);
        if (task != null) {
            task.cancel();
        }
        Nametag tag = byOwner.remove(id);
        if (tag != null) {
            byEntity.remove(tag.entityId, tag);
            tag.removeAll();
        }
        for (Nametag t : byOwner.values()) {
            synchronized (t) {
                t.viewers.remove(id);
            }
        }
    }

    public Nametag get(UUID owner) {
        return byOwner.get(owner);
    }

    Nametag byEntity(int entityId) {
        return byEntity.get(entityId);
    }

    Player player(UUID id) {
        return players.get(id);
    }

    public Collection<Nametag> all() {
        return byOwner.values();
    }

    void rekey(Nametag tag, int oldId, int newId) {
        byEntity.remove(oldId, tag);
        byEntity.put(newId, tag);
    }

    User user(Player player) {
        return PacketEvents.getAPI().getPlayerManager().getUser(player);
    }

    /** Connexion du joueur (créée au besoin) ; la connexion de PacketEvents est prise dès qu'elle est connue. */
    Link link(UUID id, User user) {
        Link l = links.computeIfAbsent(id, k -> {
            Player p = players.get(k);
            return new Link(k, user, p == null ? 0f : seat(ViaSupport.protocol(p)), this);
        });
        if (l.user == null && user != null) {
            l.user = user;
        }
        return l;
    }

    /**
     * Blocs à ajouter à la hauteur du pseudo chez un client de ce protocole (0 : inconnu, comme un client récent). Ce qui est
     * monté sur un joueur debout tient à 1,35 bloc de ses pieds jusqu'à la 1.20.1, au sommet de sa tête (1,8) ensuite : sans
     * cela, un ancien client lit le pseudo dans le visage du porteur.
     */
    static float seat(int protocol) {
        return protocol > 0 && protocol < SEAT_ON_TOP ? 0.45f : 0f;
    }

    /**
     * Passage du porteur sur son fil. Le serveur peut retirer les tâches d'un joueur (mort puis réapparition) : elle est
     * alors remise au tick suivant, et le fil principal la remet aussi si elle ne tourne plus.
     */
    void schedule(Nametag tag) {
        ScheduledTask old = tasks.remove(tag.ownerId);
        if (old != null) {
            old.cancel();
        }
        if (tag.removed || !plugin.isEnabled()) {
            return;
        }
        int interval = compiled.settings().interval;
        ScheduledTask task = tag.player.getScheduler().runAtFixedRate(plugin, t -> tag.tick(), () -> rearm(tag), 1L, interval);
        if (task != null) {
            tasks.put(tag.ownerId, task);
        }
        tag.lastTick = now();
    }

    /** Tâche du porteur retirée par le serveur : remise au tick suivant s'il est encore là. */
    private void rearm(Nametag tag) {
        if (plugin.isEnabled()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!tag.removed && tag.player.isOnline() && byOwner.get(tag.ownerId) == tag) {
                    schedule(tag);
                }
            }, 1L);
        }
    }

    /** Réapparition du porteur : son passage est relancé (fil principal). */
    public void respawned(Nametag tag) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!tag.removed && byOwner.get(tag.ownerId) == tag) {
                schedule(tag);
            }
        });
    }

    // ----------------------------------------------------------------------------------- planification

    /** Mises à jour du fil principal pour ce joueur : envoyées à la fin du tick. */
    void endOfTick(Link link) {
        endOfTick.offer(link);
    }

    /** Textes retenus par le plafond de ce joueur : nouvel essai à la fin du tick suivant. */
    void retryLater(Link link) {
        retries.offer(link);
    }

    /** Fin du tick (fil principal) : un envoi par joueur qui a des mises à jour, puis les textes retenus. */
    public void tickEnd() {
        Link l;
        while ((l = endOfTick.poll()) != null) {
            l.listed.set(false);
            l.schedule();
        }
        int n = retries.size();
        for (int i = 0; i < n && (l = retries.poll()) != null; i++) {
            l.retryListed.set(false);
            l.retry();
        }
    }

    void onOwnerThread(Nametag tag, Runnable r) {
        tag.player.getScheduler().run(plugin, t -> r.run(), null);
    }

    void onOwnerThreadLater(Nametag tag, long ticks, Runnable r) {
        tag.player.getScheduler().runDelayed(plugin, t -> r.run(), null, ticks);
    }

    // ------------------------------------------------------------------------------------------- paquets

    /** Le client {@code viewer} reçoit le porteur (paquet d'apparition) : il reçoit le pseudo juste derrière. */
    void spawned(Nametag tag, UUID viewerId, User user) {
        Player vp = players.get(viewerId);
        if (vp == null || viewerId.equals(tag.ownerId)) {
            return;
        }
        Viewer v = new Viewer(viewerId, link(viewerId, user), vp, false, tag);
        if (compiled.settings().lodEnabled) {
            v.far = tag.distance(v) > compiled.settings().lodDistance;
        }
        synchronized (tag) {
            tag.viewers.put(viewerId, v);
        }
        tag.nextText = 0;
        tag.syncNow(v, true);
    }

    /** Le client {@code viewer} a perdu le porteur (destruction ou changement de monde). */
    void lost(Nametag tag, UUID viewerId) {
        if (viewerId.equals(tag.ownerId)) {
            return;
        }
        synchronized (tag) {
            tag.viewers.remove(viewerId);
        }
    }

    /**
     * Monde du client après connexion ou réapparition : un autre monde efface toutes ses entités. Null : ses entités sont
     * effacées sans qu'il change de monde (changement de monde sans écran de chargement).
     */
    void clientWorld(UUID viewerId, String world) {
        String before = world == null ? null : clientWorlds.put(viewerId, world);
        if (before != null && before.equals(world)) {
            return;
        }
        for (Nametag t : byOwner.values()) {
            lost(t, viewerId);
        }
    }

    /** Réapparition du porteur chez lui-même : son propre pseudo est renvoyé et remonté sur lui. */
    void selfRespawned(Nametag tag) {
        synchronized (tag) {
            tag.selfView.main.reset();
            tag.selfView.extra.reset();
            tag.selfView.base = Viewer.NONE;
        }
        tag.sync(tag.selfView);
    }

    // -------------------------------------------------------------------------------------- fil principal

    /** Chaque tick, fil principal (jamais pendant le passage des mondes) : murs et rattrapage, étalés. */
    public void mainTick() {
        long now = now();
        Settings s = compiled.settings();
        if (now % 200 == 0) {
            sight.clear();
        }
        long spent = 0;
        int rays = 0;
        for (Nametag tag : byOwner.values()) {
            if ((now + tag.slot) % 100 == 0) {
                backfill(tag);
            }
            if ((now + tag.slot) % 20 == 0 && now - tag.lastTick > 3L * s.interval + 20 && tag.player.isOnline()) {
                schedule(tag);
            }
            if (s.walls != Settings.Walls.DIMMED || (now + tag.slot) % s.wallInterval != 0) {
                continue;
            }
            long start = System.nanoTime();
            rays += walls(tag, s, now);
            spent += System.nanoTime() - start;
        }
        if (spent > 0) {
            stats.walls(spent, rays);
        }
    }

    /** Murs : un rayon par paire de joueurs (le même sert dans les deux sens pendant l'intervalle). */
    private int walls(Nametag tag, Settings s, long now) {
        boolean skip = tag.hidden || tag.shift || tag.wallsHide;
        Player owner = tag.player;
        World w = owner.getWorld();
        Location eye = skip ? null : owner.getEyeLocation();
        double max = s.wallMaxDistance * s.wallMaxDistance;
        int rays = 0;
        for (Viewer v : tag.viewers.values()) {
            if (v.self) {
                continue;
            }
            boolean obscured = false;
            if (!skip && v.main.spawned) {
                Player vp = v.player;
                if (vp.getWorld() == w) {
                    Location ve = vp.getEyeLocation();
                    if (ve.distanceSquared(eye) <= max) {
                        long key = pair(tag.entityId, vp.getEntityId());
                        Long known = sight.get(key);
                        boolean visible;
                        if (known != null && now - (known >> 1) < s.wallInterval) {
                            visible = (known & 1) == 1;
                        } else {
                            visible = vp.hasLineOfSight(owner);
                            sight.put(key, (now << 1) | (visible ? 1 : 0));
                            rays++;
                        }
                        obscured = !visible;
                    }
                }
            }
            if (obscured != v.obscured) {
                v.obscured = obscured;
                tag.sync(v);
            }
        }
        return rays;
    }

    private static long pair(int a, int b) {
        int lo = Math.min(a, b);
        int hi = Math.max(a, b);
        return ((long) lo << 32) | (hi & 0xFFFFFFFFL);
    }

    /**
     * Rattrapage (fil principal) : les joueurs que le serveur fait voir au porteur et que les paquets n'ont pas
     * signalés (arrivée du plugin à chaud, paquet manqué) reçoivent le pseudo ; ceux qui ne le voient plus le perdent.
     */
    private void backfill(Nametag tag) {
        if (tag.removed || !tag.player.isOnline()) {
            return;
        }
        Set<Player> tracked;
        try {
            tracked = tag.player.getTrackedBy();
        } catch (RuntimeException e) {
            return;
        }
        for (Player p : tracked) {
            if (!tag.viewers.containsKey(p.getUniqueId()) && players.containsKey(p.getUniqueId())) {
                User u = user(p);
                if (u != null) {
                    Viewer v = new Viewer(p.getUniqueId(), link(p.getUniqueId(), u), p, false, tag);
                    synchronized (tag) {
                        tag.viewers.putIfAbsent(p.getUniqueId(), v);
                    }
                    tag.sync(tag.viewers.get(p.getUniqueId()));
                }
            }
        }
        for (Viewer v : tag.viewers.values()) {
            if (!v.self && !tracked.contains(v.player)) {
                Viewer gone;
                synchronized (tag) {
                    gone = tag.viewers.remove(v.id);
                }
                if (gone != null) {
                    gone.link.run(() -> {
                        int[] ids;
                        synchronized (tag) {
                            ids = tag.spawned(gone);
                            gone.main.reset();
                            gone.extra.reset();
                        }
                        if (ids.length > 0) {
                            Packets.send(gone.link.user, false, Packets.destroy(ids));
                        }
                    });
                }
            }
        }
        tag.sync(tag.selfView);
    }

    /** Arrêt : chaque pseudo retiré chez chaque client. */
    public void shutdown() {
        for (ScheduledTask t : tasks.values()) {
            t.cancel();
        }
        tasks.clear();
        for (Nametag t : byOwner.values()) {
            t.removeAll();
        }
        byOwner.clear();
        byEntity.clear();
    }

    /** Coût mesuré depuis la précédente lecture (debug). */
    public static final class Stats {
        private final java.util.concurrent.atomic.LongAdder refreshNanos = new java.util.concurrent.atomic.LongAdder();
        private final java.util.concurrent.atomic.LongAdder refreshes = new java.util.concurrent.atomic.LongAdder();
        private final java.util.concurrent.atomic.LongAdder wallNanos = new java.util.concurrent.atomic.LongAdder();
        private final java.util.concurrent.atomic.LongAdder rays = new java.util.concurrent.atomic.LongAdder();
        private final java.util.concurrent.atomic.LongAdder packets = new java.util.concurrent.atomic.LongAdder();
        private final java.util.concurrent.atomic.LongAdder bytes = new java.util.concurrent.atomic.LongAdder();
        private final java.util.concurrent.atomic.LongAdder held = new java.util.concurrent.atomic.LongAdder();
        private volatile long since = System.nanoTime();

        /** Valeurs depuis la dernière lecture, remises à zéro. */
        public record Window(double seconds, long refreshes, double refreshMicros, long rays, double rayMicros, long packets,
                             long bytes, long held) {
        }

        void refresh(long nanos) {
            refreshNanos.add(nanos);
            refreshes.increment();
        }

        void walls(long nanos, int count) {
            wallNanos.add(nanos);
            rays.add(count);
        }

        void packet() {
            packets.increment();
        }

        void packets(int n) {
            packets.add(n);
        }

        void bytes(int n) {
            bytes.add(n);
        }

        void held() {
            held.increment();
        }

        public synchronized Window take() {
            long now = System.nanoTime();
            long n = refreshes.sumThenReset();
            long ns = refreshNanos.sumThenReset();
            long r = rays.sumThenReset();
            long wn = wallNanos.sumThenReset();
            long p = packets.sumThenReset();
            Window w = new Window((now - since) / 1e9, n, n == 0 ? 0 : ns / 1000.0 / n, r, r == 0 ? 0 : wn / 1000.0 / r, p,
                    bytes.sumThenReset(), held.sumThenReset());
            since = now;
            return w;
        }
    }
}
