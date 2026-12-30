package org.Cry_Legende.sHNametags.tag;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.User;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.Cry_Legende.sHNametags.config.Settings;
import org.Cry_Legende.socle.ViaSupport;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;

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
    /** Paire de joueurs → tick de son dernier rayon et ce qu'il a vu (bit 0). */
    private final Map<Long, Long> sight = new HashMap<>();
    /** Pseudos dont c'est le tour de regarder les murs, refait à chaque tick. */
    private final List<Nametag> due = new ArrayList<>();
    private final Location viewerAt = new Location(null, 0, 0, 0);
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

    /** Pseudos simples ou complets pour ce joueur qui regarde (effets visuels réduits ou non). */
    public void simple(UUID viewer, boolean simple) {
        Link link = links.get(viewer);
        if (link == null || link.simple == simple) {
            return;
        }
        link.simple = simple;
        for (Nametag t : byOwner.values()) {
            Viewer v = t.viewers.get(viewer);
            if (v != null) {
                if (!simple) {
                    v.cut = false;
                }
                // son texte est refait au prochain passage du porteur, puis envoyé
                t.nextText = 0;
                t.sync(v);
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
        v.cut = v.link.simple && tag.distance(v) > compiled.settings().simpleDistance;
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
        due.clear();
        for (Nametag tag : byOwner.values()) {
            if ((now + tag.slot) % 100 == 0) {
                backfill(tag);
            }
            if ((now + tag.slot) % 20 == 0 && now - tag.lastTick > 3L * s.interval + 20 && tag.player.isOnline()) {
                schedule(tag);
            }
            if (s.walls == Settings.Walls.DIMMED && now >= tag.wallsDue) {
                due.add(tag);
            }
        }
        if (due.isEmpty()) {
            return;
        }
        long start = System.nanoTime();
        int rays = turns(due, t -> t.wallsDue, s.wallRaysPerTick, t -> walls(t, s, now));
        stats.walls(System.nanoTime() - start, rays);
    }

    /**
     * Fait passer ceux dont c'est le tour, le plus en retard d'abord, jusqu'à ce que {@code budget} rayons soient lancés. Les
     * autres gardent leur tour : une foule se partage les rayons d'un tick, personne n'est oublié. Rend les rayons lancés.
     */
    static <T> int turns(List<T> due, ToLongFunction<T> since, int budget, ToIntFunction<T> work) {
        due.sort(Comparator.comparingLong(since));
        int rays = 0;
        for (int i = 0; i < due.size() && rays < budget; i++) {
            rays += work.applyAsInt(due.get(i));
        }
        return rays;
    }

    /** Prochain tour de murs : tous les {@code interval} ticks, à un tick propre à chaque pseudo ({@code slot}). */
    static long nextWalls(long now, int slot, int interval) {
        return now + interval - Math.floorMod(now + slot, interval);
    }

    /**
     * Murs : un rayon par paire de joueurs (un second au travers des blocs transparents si un bloc arrête le premier), le même
     * résultat sert dans les deux sens. Rend les rayons lancés.
     */
    private int walls(Nametag tag, Settings s, long now) {
        boolean skip = tag.hidden || tag.shift || tag.wallsHide;
        Player owner = tag.player;
        World w = owner.getWorld();
        double max = s.wallMaxDistance * s.wallMaxDistance;
        long before = tag.wallsSeen;
        tag.wallsSeen = now;
        tag.wallsDue = nextWalls(now, tag.slot, s.wallInterval);
        int rays = 0;
        for (Viewer v : tag.viewers.values()) {
            if (v.self) {
                continue;
            }
            boolean obscured = false;
            // un pseudo simple caché par un mur n'est plus chez lui : son mur se regarde quand même, pour le lui rendre
            if (!skip && (v.main.spawned || v.obscured && v.link.simple)) {
                Player vp = v.player;
                Location at = vp.getLocation(viewerAt);
                if (at.getWorld() == w) {
                    double dx = at.getX() - tag.x;
                    double dy = at.getY() - tag.y;
                    double dz = at.getZ() - tag.z;
                    if (dx * dx + dy * dy + dz * dz <= max) {
                        long key = pair(tag.entityId, vp.getEntityId());
                        Long known = sight.get(key);
                        boolean visible;
                        // Rayon lancé depuis le dernier tour de ce pseudo (par l'autre joueur de la paire) : il sert encore
                        if (known != null && (known >> 1) > before) {
                            visible = (known & 1) == 1;
                        } else {
                            visible = vp.hasLineOfSight(owner);
                            rays++;
                            if (!visible && !s.seeThroughBlocks.isEmpty()) {
                                visible = seesThrough(vp, owner, s.seeThroughBlocks);
                                rays++;
                            }
                            sight.put(key, (now << 1) | (visible ? 1 : 0));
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

    /**
     * Vrai si rien d'opaque ne sépare les yeux des deux joueurs : le rayon du jeu s'arrête aussi sur le verre et la barrière,
     * celui-ci passe au travers des blocs de {@code clear}. Lancé seulement quand le premier s'est arrêté.
     */
    private static boolean seesThrough(Player viewer, Player owner, Set<Material> clear) {
        Location from = viewer.getEyeLocation();
        Vector way = owner.getEyeLocation().toVector().subtract(from.toVector());
        double length = way.length();
        return length < 1.0E-3 || viewer.getWorld().rayTraceBlocks(from, way, length, FluidCollisionMode.NEVER, true,
                block -> !clear.contains(block.getType())) == null;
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
                    tag.drop(gone);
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
