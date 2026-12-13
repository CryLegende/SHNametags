package org.Cry_Legende.sHNametags.tag;

import com.github.retrooper.packetevents.netty.channel.ChannelHelper;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import org.Cry_Legende.sHNametags.config.Settings;
import org.Cry_Legende.sHNametags.text.Format;
import org.Cry_Legende.sHNametags.text.Line;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pseudo d'un joueur (le porteur) : un affichage de texte envoyé à chaque client qui a le porteur, monté sur lui.
 * <ul>
 *   <li>Le passage du porteur ({@link #tick}) tourne sur son propre fil (planificateur de l'entité) : placeholders,
 *   groupe, état (invisible, taille, posture). Rien n'est calculé pour un pseudo que personne ne voit.</li>
 *   <li>Ce qu'un client reçoit est décidé et écrit dans son fil réseau ({@link #sync}) à partir de l'état du moment,
 *   sous le verrou du pseudo : un ordre d'arrivée différent entre fils ne peut ni oublier ni ressusciter un affichage.</li>
 *   <li>Un seul identifiant d'entité par porteur, gardé jusqu'à sa déconnexion : un nouvel envoi remplace toujours
 *   l'ancien chez le client.</li>
 * </ul>
 */
public final class Nametag {

    private static final JoinConfiguration NEWLINES = JoinConfiguration.newlines();

    private record Cached(String value, long expires) {
    }

    final Tags tags;
    final UUID ownerId;
    final String ownerName;
    final Player player;
    final int displayId;
    final UUID displayUuid = UUID.randomUUID();
    /** Décalage du passage des murs (étale les porteurs sur l'intervalle). */
    final int slot;
    final Map<UUID, Viewer> viewers = new ConcurrentHashMap<>();
    final Viewer selfView;

    volatile int entityId;
    volatile boolean removed;
    /** Dernier passage (tick du serveur) : le fil principal relance un passage qui ne tourne plus. */
    volatile long lastTick;
    volatile String lastThread = "";
    /** Tick où le porteur a été vu visible pour la première fois après avoir été caché (-1 : pas en cours). */
    private long visibleSince = -1;

    // État du porteur (écrit par son passage, ses évènements ou son fil réseau)
    volatile boolean hidden = true;
    volatile boolean shift;
    volatile float scale = 1f;
    volatile boolean showOwn;
    volatile boolean cameraSelf = true;
    volatile boolean wallsHide;
    volatile boolean poseFree;
    volatile boolean headroom = true;
    volatile Pose pose = Pose.STANDING;
    volatile long lastInput = Long.MIN_VALUE / 2;
    volatile double x;
    volatile double y;
    volatile double z;
    volatile World world;
    /** Prochain passage avec les textes : avancé à 0 pour un passage complet tout de suite. */
    volatile long nextText;

    // Textes envoyés (null : identique à animated)
    volatile Component animated = Component.empty();
    volatile Component still;
    volatile String group = "";

    // Fil du porteur seulement
    private final Map<String, Cached> values = new HashMap<>();
    private final Map<Line, String> lastRaw = new IdentityHashMap<>();
    private final Map<Line, Component> lastComponent = new IdentityHashMap<>();
    /** Lignes à {phase} : un composant par texte déjà vu (le dégradé repasse par les mêmes 21 phases). */
    private final Map<Line, Map<String, Component>> phases = new IdentityHashMap<>();
    private final Map<Component, Boolean> blank = new IdentityHashMap<>();
    private List<Component> lastAnimatedLines = List.of();
    private List<Component> lastStillLines = List.of();
    private Compiled.Group chosen;
    private int chosenRender;
    /** Augmente à chaque valeur de placeholder qui change : une ligne mise en forme à la même version est à jour. */
    private long valueVersion;
    private final Map<Line, Long> lineVersion = new IdentityHashMap<>();
    private long groupChecked = Long.MIN_VALUE / 2;

    Nametag(Tags tags, Player player, int displayId, int slot, boolean showOwn) {
        this.tags = tags;
        this.player = player;
        this.ownerId = player.getUniqueId();
        this.ownerName = player.getName();
        this.displayId = displayId;
        this.slot = slot;
        this.showOwn = showOwn;
        this.entityId = player.getEntityId();
        this.selfView = new Viewer(ownerId, tags.user(player), player, true);
        Location l = player.getLocation();
        this.x = l.getX();
        this.y = l.getY();
        this.z = l.getZ();
        this.world = l.getWorld();
        viewers.put(ownerId, selfView);
    }

    // ---------------------------------------------------------------------------------------------------- passage

    /** Passage du porteur, sur son fil, toutes les {@code refresh.interval} ticks. */
    void tick() {
        if (removed || !player.isOnline()) {
            return;
        }
        long start = System.nanoTime();
        long now = tags.now();
        lastTick = now;
        lastThread = Thread.currentThread().getName();
        Compiled compiled = tags.compiled();
        Settings s = compiled.settings();
        Location l = player.getLocation();
        x = l.getX();
        y = l.getY();
        z = l.getZ();
        world = l.getWorld();
        int id = player.getEntityId();
        if (id != entityId) {
            tags.rekey(this, entityId, id);
            entityId = id;
        }
        wallsHide = s.walls == Settings.Walls.HIDDEN || (world != null && s.hiddenWorlds.contains(world.getName()));
        boolean spectator = player.getGameMode() == GameMode.SPECTATOR;
        boolean nowHidden = player.isDead() || spectator || player.isInvisible()
                || player.hasPotionEffect(PotionEffectType.INVISIBILITY);
        // Redevenu visible : le pseudo revient au tick suivant, après le paquet du serveur qui montre le corps
        if (!nowHidden && hidden) {
            if (visibleSince < 0 || visibleSince > now) {
                visibleSince = now;
                tags.onOwnerThreadLater(this, 1, this::tick);
                nowHidden = true;
            } else if (visibleSince == now) {
                nowHidden = true;
            }
        } else if (nowHidden) {
            visibleSince = -1;
        }
        float nowScale = s.followScale ? ownerScale() : 1f;
        pose = player.getPose();
        poseFree = !(player.isFlying() || player.isGliding() || player.isSwimming() || player.isSleeping()
                || player.isRiptiding() || player.isInsideVehicle() || player.isDead() || spectator);
        if (s.instantPose && pose == Pose.SNEAKING) {
            headroom = headroomToStand();
        }
        boolean serverShift = player.isSneaking();
        boolean stateChanged = false;
        if (serverShift != shift && now - lastInput > 3) {
            shift = serverShift;
            stateChanged = true;
        }
        boolean appears = false;
        if (nowHidden != hidden || Math.abs(nowScale - scale) > 1e-4f) {
            appears = hidden && !nowHidden;
            synchronized (this) {
                hidden = nowHidden;
                scale = nowScale;
            }
            stateChanged = true;
            nextText = 0;
        }
        // Un pseudo qui réapparaît part avec son texte du moment : envoi après la relecture plus bas
        if (stateChanged && !appears) {
            syncAll();
            stateChanged = false;
        }
        if (hidden || !anyoneWants()) {
            if (stateChanged) {
                syncAll();
            }
            return;
        }

        // Cadence : plus personne de proche, moins de passages (distances lues une seule fois par passage)
        if (now < nextText) {
            return;
        }
        boolean anyNear = selfWanted();
        boolean anyFar = false;
        boolean lodChanged = false;
        double nearest = anyNear ? 0 : Double.MAX_VALUE;
        for (Viewer v : viewers.values()) {
            if (v.self) {
                continue;
            }
            double d = distance(v);
            nearest = Math.min(nearest, d);
            boolean far = s.lodEnabled && (v.far ? d > s.lodDistance - s.lodHysteresis : d > s.lodDistance);
            if (far != v.far) {
                v.far = far;
                lodChanged = true;
            }
            anyNear |= !far;
            anyFar |= far;
        }
        nextText = now + interval(s, nearest);

        if (now - groupChecked >= s.placeholderTtl || chosen == null || chosenRender != compiled.render()) {
            chosen = pickGroup(compiled);
            chosenRender = compiled.render();
            groupChecked = now;
        }
        Compiled.Group g = chosen;
        Component newAnimated = animated;
        Component newStill = still;
        if (g == null) {
            newAnimated = Component.empty();
            newStill = null;
        } else {
            if (anyNear) {
                List<Component> lines = build(g, s, now, false);
                if (!same(lines, lastAnimatedLines)) {
                    lastAnimatedLines = lines;
                    newAnimated = Component.join(NEWLINES, lines);
                }
            }
            if (!g.animated()) {
                newStill = null;
            } else if (anyFar) {
                List<Component> lines = build(g, s, now, true);
                if (!same(lines, lastStillLines) || still == null) {
                    lastStillLines = lines;
                    newStill = Component.join(NEWLINES, lines);
                }
            }
        }
        group = g == null ? "" : g.name();
        if (newAnimated != animated || newStill != still || lodChanged || stateChanged) {
            synchronized (this) {
                animated = newAnimated;
                still = newStill;
            }
            syncAll();
        }
        tags.stats.refresh(System.nanoTime() - start);
    }

    /** Mêmes composants, dans le même ordre : une ligne inchangée garde son composant (aucun envoi). */
    private static boolean same(List<Component> a, List<Component> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i) != b.get(i)) {
                return false;
            }
        }
        return true;
    }

    private Compiled.Group pickGroup(Compiled compiled) {
        List<Compiled.Group> groups = compiled.groups();
        for (Compiled.Group g : groups) {
            if (g.permission().isEmpty() || player.hasPermission(g.permission())) {
                return g;
            }
        }
        return groups.isEmpty() ? null : groups.getLast();
    }

    /** Lignes à afficher, de haut en bas : blocs du dernier au premier, lignes de chaque bloc dans l'ordre. */
    private List<Component> build(Compiled.Group g, Settings s, long now, boolean stillVersion) {
        List<Component> out = new ArrayList<>();
        List<Compiled.Block> blocks = g.blocks();
        for (int b = blocks.size() - 1; b >= 0; b--) {
            Compiled.Block block = blocks.get(b);
            if (block.condition() != null) {
                String value = Settings.normalize(value(block.conditionToken(), s, now));
                if (block.condition().values().contains(value) == block.condition().negate()) {
                    continue;
                }
            }
            for (Line line : block.lines()) {
                Line used = stillVersion && line.still() != null ? line.still() : line;
                Component c = render(used, s, now);
                if (blank.size() > 256) {
                    blank.clear();
                }
                if (s.removeEmptyLines && blank.computeIfAbsent(c, x -> Format.plain(x).isBlank())) {
                    continue;
                }
                out.add(c);
            }
        }
        return out;
    }

    private Component render(Line line, Settings s, long now) {
        List<Object> parts = line.parts();
        String[] got = new String[parts.size()];
        for (int i = 0; i < got.length; i++) {
            if (parts.get(i) instanceof Line.Token t) {
                got[i] = value(t, s, now);
            }
        }
        // Aucune valeur changée depuis sa dernière mise en forme et pas de {phase} : même texte, rien à refaire
        Long seen = lineVersion.get(line);
        if (!line.hasPhase() && seen != null && seen == valueVersion) {
            return lastComponent.get(line);
        }
        lineVersion.put(line, valueVersion);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < got.length; i++) {
            b.append(got[i] != null ? got[i] : (String) parts.get(i));
        }
        String raw = line.hasPhase() ? Line.withPhase(b.toString(), now) : b.toString();
        if (raw.equals(lastRaw.get(line))) {
            return lastComponent.get(line);
        }
        Component c;
        if (line.hasPhase()) {
            Map<String, Component> known = phases.computeIfAbsent(line, k -> new HashMap<>());
            c = known.get(raw);
            if (c == null) {
                if (known.size() >= 64) {
                    known.clear();
                }
                c = Format.parse(raw);
                known.put(raw, c);
            }
        } else {
            c = Format.parse(raw);
        }
        lastRaw.put(line, raw);
        lastComponent.put(line, c);
        return c;
    }

    /** Valeur d'un placeholder, relue quand sa durée de vie est passée, puis remplacée selon {@code replacements}. */
    private String value(Line.Token t, Settings s, long now) {
        Cached c = values.get(t.key());
        if (c != null && now < c.expires()) {
            return c.value();
        }
        String v = tags.papi().apply(player, t.text());
        Map<String, String> replace = s.replacements.get(t.key());
        if (replace != null) {
            String r = replace.get(Settings.normalize(v));
            if (r != null) {
                v = r;
            }
        }
        if (c == null || !c.value().equals(v)) {
            valueVersion++;
        }
        values.put(t.key(), new Cached(v, now + s.placeholderIntervals.getOrDefault(t.key(), s.placeholderTtl)));
        return v;
    }

    /** Après un rechargement : tout est relu au prochain passage. */
    void forget() {
        nextText = 0;
        tags.onOwnerThread(this, () -> {
            values.clear();
            lastRaw.clear();
            lastComponent.clear();
            phases.clear();
            lineVersion.clear();
            blank.clear();
            lastAnimatedLines = List.of();
            lastStillLines = List.of();
            chosen = null;
        });
    }

    private static int interval(Settings s, double nearest) {
        if (!s.distanceEnabled || nearest <= s.near) {
            return s.interval;
        }
        if (nearest >= s.far) {
            return s.maxInterval;
        }
        double f = Math.pow((nearest - s.near) / (s.far - s.near), s.curve);
        return s.interval + (int) Math.round((s.maxInterval - s.interval) * f);
    }

    double distance(Viewer v) {
        Location l = v.player.getLocation();
        if (l.getWorld() != world) {
            return Double.MAX_VALUE;
        }
        double dx = l.getX() - x;
        double dy = l.getY() - y;
        double dz = l.getZ() - z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private boolean anyoneWants() {
        return selfWanted() || viewers.size() > 1;
    }

    private boolean selfWanted() {
        return showOwn && cameraSelf;
    }

    private float ownerScale() {
        AttributeInstance a = player.getAttribute(Attribute.SCALE);
        return a == null ? 1f : (float) a.getValue();
    }

    /** Hitbox debout (celle d'accroupi relevée à 1,8 / 1,5 de sa hauteur) libre de tout bloc plein. */
    private boolean headroomToStand() {
        BoundingBox box = player.getBoundingBox();
        double top = box.getMinY() + box.getHeight() * (1.8 / 1.5);
        World w = player.getWorld();
        int fromY = (int) Math.floor(box.getMaxY());
        int toY = (int) Math.floor(top - 1.0e-4);
        int[] xs = {(int) Math.floor(box.getMinX() + 1.0e-4), (int) Math.floor(box.getMaxX() - 1.0e-4)};
        int[] zs = {(int) Math.floor(box.getMinZ() + 1.0e-4), (int) Math.floor(box.getMaxZ() - 1.0e-4)};
        for (int bx : xs) {
            for (int bz : zs) {
                for (int by = fromY; by <= toY; by++) {
                    if (!w.getBlockAt(bx, by, bz).isPassable()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    // ---------------------------------------------------------------------------------------------- évènements

    /** Touche d'accroupissement (fil réseau du porteur) : opacité tout de suite, posture prédite si sûre. */
    void input(boolean pressed) {
        if (pressed == shift || removed) {
            return;
        }
        lastInput = tags.now();
        synchronized (this) {
            shift = pressed;
        }
        syncAll();
        Settings s = tags.compiled().settings();
        if (!s.instantPose || hidden || !poseFree) {
            return;
        }
        Pose current = pose;
        if (pressed ? current != Pose.STANDING : current != Pose.SNEAKING) {
            return;
        }
        if (!pressed && !headroom) {
            return;
        }
        sendPose(pressed);
        tags.onOwnerThreadLater(this, 2, () -> {
            Pose real = player.getPose();
            pose = real;
            boolean crouching = real == Pose.SNEAKING;
            if (crouching != pressed && (real == Pose.SNEAKING || real == Pose.STANDING)) {
                sendPose(crouching);
            }
        });
    }

    private void sendPose(boolean crouching) {
        for (Viewer v : viewers.values()) {
            if (!v.self) {
                tags.inLoop(v, () -> Packets.send(v.user, false, Packets.pose(entityId, crouching)));
            }
        }
    }

    /** Taille lue dans le paquet d'attributs envoyé au porteur (fil réseau du porteur). */
    void scale(float value) {
        if (!tags.compiled().settings().followScale || Math.abs(value - scale) < 1e-4f) {
            return;
        }
        synchronized (this) {
            scale = value;
        }
        syncAll();
    }

    public void hiddenNow(boolean value) {
        if (value == hidden) {
            return;
        }
        synchronized (this) {
            hidden = value;
        }
        nextText = 0;
        syncAll();
    }

    public boolean showOwn() {
        return showOwn;
    }

    /** Un évènement va changer l'état au tick suivant : passage complet à ce moment-là, sur le fil du porteur. */
    public void recheckSoon() {
        nextText = 0;
        tags.onOwnerThreadLater(this, 1, this::tick);
    }

    public void showOwn(boolean value) {
        showOwn = value;
        nextText = 0;
        sync(selfView);
    }

    void camera(boolean self) {
        cameraSelf = self;
        nextText = 0;
        sync(selfView);
    }

    // ------------------------------------------------------------------------------------------------- envoi

    /** Remet à jour tous les clients (chacun dans son fil réseau). */
    void syncAll() {
        for (Viewer v : viewers.values()) {
            sync(v);
        }
    }

    /** Demande une mise à jour de ce client ; une seule attend à la fois. */
    void sync(Viewer v) {
        if (v.pending.compareAndSet(false, true)) {
            tags.inLoop(v, () -> {
                v.pending.set(false);
                syncNow(v, false);
            });
        }
    }

    /**
     * Met le client à jour d'après l'état du moment (fil réseau du joueur). {@code inBundle} : appelé juste après
     * l'apparition du porteur, dans le lot du serveur (pas de délimiteurs en plus).
     */
    void syncNow(Viewer v, boolean inBundle) {
        synchronized (this) {
            if (viewers.get(v.id) != v) {
                return;
            }
            boolean want = !removed && !hidden && (!v.self || (showOwn && cameraSelf));
            if (!want) {
                if (v.spawned) {
                    v.spawned = false;
                    v.text = null;
                    Packets.send(v.user, false, Packets.destroy(displayId));
                    tags.stats.packet();
                }
                return;
            }
            Compiled compiled = tags.compiled();
            Settings s = compiled.settings();
            Component text = v.far && still != null ? still : animated;
            byte opacity;
            boolean seeThrough;
            if (shift) {
                opacity = s.sneakOpacity;
                seeThrough = false;
            } else if (s.walls == Settings.Walls.VISIBLE) {
                opacity = -1;
                seeThrough = true;
            } else if (v.obscured && !v.self && !wallsHide && s.walls == Settings.Walls.DIMMED) {
                opacity = s.wallOpacity;
                seeThrough = true;
            } else {
                opacity = -1;
                seeThrough = false;
            }
            float sc = scale;
            float ty = s.height * sc;
            List<EntityData<?>> data = new ArrayList<>(9);
            boolean full = !v.spawned || v.render != compiled.render();
            if (full || Math.abs(ty - v.translation) > 1e-5f) {
                data.add(Packets.translation(ty));
            }
            if (full || Math.abs(sc - v.scale) > 1e-5f) {
                data.add(Packets.scale(sc));
            }
            if (full) {
                data.add(Packets.billboard(s.billboard));
                data.add(Packets.viewRange(s.viewRange));
                data.add(Packets.lineWidth(s.lineWidth));
                data.add(Packets.background(s.background));
            }
            if (full || text != v.text) {
                data.add(Packets.text(text));
            }
            if (full || opacity != v.opacity) {
                data.add(Packets.opacity(opacity));
            }
            if (full || seeThrough != v.seeThrough) {
                data.add(Packets.style(s.shadow, seeThrough));
            }
            v.text = text;
            v.opacity = opacity;
            v.seeThrough = seeThrough;
            v.scale = sc;
            v.translation = ty;
            v.render = compiled.render();
            if (!v.spawned) {
                v.spawned = true;
                Packets.send(v.user, !inBundle,
                        Packets.spawn(displayId, displayUuid, x, y + 1.8 * sc + ty, z),
                        Packets.metadata(displayId, data),
                        Packets.passengers(entityId, v.base, displayId));
                tags.stats.packets(3);
            } else if (!data.isEmpty()) {
                Packets.send(v.user, false, Packets.metadata(displayId, data));
                tags.stats.packet();
            }
        }
    }

    /** Retire l'affichage chez tout le monde (départ du porteur, arrêt du plugin). */
    void removeAll() {
        synchronized (this) {
            removed = true;
            for (Viewer v : viewers.values()) {
                if (v.spawned) {
                    v.spawned = false;
                    Packets.send(v.user, false, Packets.destroy(displayId));
                }
            }
            viewers.clear();
        }
    }

    /** État pour /shnametags debug. */
    public record Debug(String group, boolean hidden, boolean shift, float scale, boolean showOwn, String lines,
                        List<Seen> viewers, long ticksSinceRefresh, String thread) {
        public record Seen(String name, boolean far, boolean obscured) {
        }
    }

    public Debug debug() {
        List<Debug.Seen> seen = new ArrayList<>();
        for (Viewer v : viewers.values()) {
            if (!v.self) {
                seen.add(new Debug.Seen(v.player.getName(), v.far, v.obscured));
            }
        }
        return new Debug(group, hidden, shift, scale, showOwn, Format.plain(animated).replace("\n", " | "), seen,
                tags.now() - lastTick, lastThread);
    }
}
