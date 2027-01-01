package org.Cry_Legende.sHNametags.tag;

import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHNametags.config.Settings;
import org.Cry_Legende.sHNametags.text.Format;
import org.Cry_Legende.sHNametags.text.Line;
import org.Cry_Legende.sHNametags.text.Wire;
import org.Cry_Legende.socle.Porteur;
import org.Cry_Legende.socle.Variables;
import org.bukkit.Bukkit;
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
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pseudo d'un joueur (le porteur) : un affichage de texte envoyé à chaque client qui a le porteur, monté sur lui, et un
 * second quand des lignes bougent à côté de lignes fixes assez lourdes (voir {@link Layout}).
 * <ul>
 *   <li>Le passage du porteur ({@link #tick}) tourne sur son propre fil (planificateur de l'entité) : placeholders,
 *   groupe, état (invisible, taille, posture). Rien n'est calculé pour un pseudo que personne ne voit.</li>
 *   <li>Ce qu'un client reçoit est décidé sous le verrou du pseudo, à partir de l'état du moment, puis écrit dans son
 *   fil réseau ({@link #syncNow}) : un ordre d'arrivée différent entre fils ne peut ni oublier ni ressusciter un
 *   affichage.</li>
 *   <li>Deux identifiants d'entité par porteur, gardés jusqu'à sa déconnexion : un nouvel envoi remplace toujours
 *   l'ancien chez le client.</li>
 *   <li>Un affichage naît toujours là où le porteur est à cet instant : né dans un endroit que le client n'a pas chargé, il n'en
 *   bougerait plus jamais (voir {@link Porteur}).</li>
 * </ul>
 */
public final class Nametag {

    /** Hauteur d'une ligne d'un affichage de texte, en blocs, à la taille 1 (10 pixels de 1/40 de bloc). */
    static final float LINE = 0.25f;
    /** Blocs par pixel de texte. */
    private static final float PIXEL = 0.025f;
    /** Une ligne qui a changé deux fois dans cette fenêtre (ticks) bouge : elle va dans le second affichage. */
    static final long MOTION_WINDOW = 100;

    /**
     * Dernière lecture d'un placeholder : ce qu'il a rendu et ce qu'on en tire, qui n'est refait que s'il rend autre
     * chose (ou que ses remplacements ont changé).
     */
    private static final class Cached {
        final String raw;
        final Map<String, String> replace;
        final String value;
        long expires;
        private String compared;

        Cached(String raw, Map<String, String> replace) {
            this.raw = raw;
            this.replace = replace;
            String replaced = replace == null ? null : replace.get(Settings.normalize(raw));
            this.value = replaced != null ? replaced : raw;
        }

        /** Valeur comparée à celles d'une condition. */
        String compared() {
            if (compared == null) {
                compared = Settings.normalize(value);
            }
            return compared;
        }
    }

    /** Ligne affichée : la ligne de la config (repère stable) et son texte du moment. */
    private record Built(Line line, Component text) {
    }

    /**
     * Ce que montrent les affichages : texte de l'affichage principal et du second (null : un seul affichage), et pour
     * chacun le nombre de lignes sous sa ligne la plus basse (décalage vers le haut). Les lignes de l'autre affichage
     * restent vides : chaque ligne garde exactement la place qu'elle aurait dans un affichage unique.
     */
    record Layout(Wire.Text main, int mainShift, Wire.Text extra, int extraShift) {
        static final Layout EMPTY = new Layout(Wire.Text.EMPTY, 0, null, 0);
    }

    /** Clé de cache : les mêmes composants, dans le même ordre (comparés par identité). */
    private record Rows(Component[] rows) {
        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Rows r) || r.rows.length != rows.length) {
                return false;
            }
            for (int i = 0; i < rows.length; i++) {
                if (r.rows[i] != rows[i]) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public int hashCode() {
            int h = 1;
            for (Component c : rows) {
                h = 31 * h + System.identityHashCode(c);
            }
            return h;
        }
    }

    /** Ce que reçoit un joueur : tout, le texte immobile (de loin), ou le pseudo simple (effets visuels réduits). */
    private enum Kind { FULL, STILL, SIMPLE }

    private static final Line.Token FIGHTING = new Line.Token("%shnametags_zone_combat%", "%shnametags_zone_combat%");

    final Tags tags;
    final UUID ownerId;
    final String ownerName;
    final Player player;
    final int displayId;
    final UUID displayUuid = UUID.randomUUID();
    final int extraId;
    final UUID extraUuid = UUID.randomUUID();
    /** Le second affichage a déjà existé : sa destruction est ajoutée à celle du porteur. */
    volatile boolean extraEver;
    /** Décalage du passage des murs (étale les porteurs sur l'intervalle). */
    final int slot;
    // Fil principal : tick à partir duquel c'est son tour de regarder les murs, et tick de son dernier tour
    long wallsDue;
    long wallsSeen = -1;
    final Map<UUID, Viewer> viewers = new ConcurrentHashMap<>();
    final Viewer selfView;

    volatile int entityId;
    volatile boolean removed;
    /** Dernier passage (tick du serveur) : le fil principal relance un passage qui ne tourne plus. */
    volatile long lastTick;
    volatile String lastThread = "";
    /** Tick où le porteur a été vu visible pour la première fois après avoir été caché (-1 : pas en cours). */
    private long visibleSince = -1;
    /** Tick où le passage a vu une autre taille que celle envoyée (-1 : la même). */
    private long scaleSince = -1;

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

    // Textes envoyés (still null : identique à layout)
    volatile Layout layout = Layout.EMPTY;
    volatile Layout still;
    /** Pour les joueurs qui ont réduit leurs effets visuels (null : aucun ne le voit). */
    volatile Layout simple;
    volatile String group = "";

    // Fil du porteur seulement
    private final Map<String, Cached> values = new HashMap<>();
    private final Map<Line, String> lastRaw = new IdentityHashMap<>();
    private final Map<Line, Component> lastComponent = new IdentityHashMap<>();
    private final Map<Component, Boolean> blank = new IdentityHashMap<>();
    /** Lignes qui bougent : dernier composant vu, tick du dernier changement et du précédent. */
    private final Map<Line, Component> motionSeen = new IdentityHashMap<>();
    private final Map<Line, long[]> motion = new IdentityHashMap<>();
    /** Textes déjà mis en forme pour le fil (les 21 phases d'un dégradé reviennent sans cesse). */
    private final Map<Rows, Wire.Text> wire = new HashMap<>();
    private final Location here = new Location(null, 0, 0, 0);
    private final Location there = new Location(null, 0, 0, 0);
    private List<Built> lastNear = List.of();
    private List<Built> lastFar = List.of();
    private List<Built> lastSimple = List.of();
    private long lastMoving;
    private boolean split;
    private Compiled.Group chosen;
    private int chosenRender;
    /** Augmente à chaque valeur de placeholder qui change : une ligne mise en forme à la même version est à jour. */
    private long valueVersion;
    private final Map<Line, Long> lineVersion = new IdentityHashMap<>();
    private long groupChecked = Long.MIN_VALUE / 2;

    Nametag(Tags tags, Player player, int displayId, int slot, boolean showOwn, Link selfLink) {
        this.tags = tags;
        this.player = player;
        this.ownerId = player.getUniqueId();
        this.ownerName = player.getName();
        this.displayId = displayId;
        this.extraId = SpigotReflectionUtil.generateEntityId();
        this.slot = slot;
        this.showOwn = showOwn;
        this.entityId = player.getEntityId();
        this.selfView = new Viewer(ownerId, selfLink, player, true, this);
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
        Location l = player.getLocation(here);
        boolean jumped = l.getWorld() != world || Porteur.loin(l.getX() - x, l.getZ() - z);
        x = l.getX();
        y = l.getY();
        z = l.getZ();
        world = l.getWorld();
        if (jumped) {
            // Téléportation, réapparition, autre monde : son propre pseudo a pu rester là-bas dans son jeu, il renaît ici
            drop(selfView);
            sync(selfView);
        }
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
        // La taille arrive d'habitude par le paquet d'attributs du porteur (fil réseau, au même moment que chez ceux qui
        // le voient) ; le passage ne la prend lui-même que si ce paquet n'est pas venu au bout de quelques ticks
        boolean scaleDue = false;
        if (Math.abs(nowScale - scale) > 1e-4f) {
            if (scaleSince < 0) {
                scaleSince = now;
            }
            scaleDue = !s.followScale || now - scaleSince >= 4;
        } else {
            scaleSince = -1;
        }
        boolean appears = false;
        if (nowHidden != hidden || scaleDue) {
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
        boolean anySimple = selfWanted() && selfView.link.simple;
        boolean anyNear = selfWanted() && !anySimple;
        boolean anyFar = false;
        boolean lodChanged = false;
        double nearest = anyNear || anySimple ? 0 : Double.MAX_VALUE;
        for (Viewer v : viewers.values()) {
            if (v.self) {
                continue;
            }
            double d = distance(v, there);
            nearest = Math.min(nearest, d);
            if (v.link.simple) {
                boolean cut = v.cut ? d > s.simpleDistance - s.lodHysteresis : d > s.simpleDistance;
                lodChanged |= cut != v.cut;
                v.cut = cut;
                anySimple |= !cut;
                continue;
            }
            boolean far = s.lodEnabled && (v.far ? d > s.lodDistance - s.lodHysteresis : d > s.lodDistance);
            if (far != v.far) {
                v.far = far;
                lodChanged = true;
            }
            anyNear |= !far;
            anyFar |= far;
        }
        nextText = now + interval(s, nearest);

        boolean chosenChanged = false;
        if (now - groupChecked >= s.groupTtl || chosen == null || chosenRender != compiled.render()) {
            Compiled.Group before = chosen;
            chosen = pickGroup(compiled);
            chosenChanged = chosen != before || chosenRender != compiled.render();
            chosenRender = compiled.render();
            groupChecked = now;
        }
        Compiled.Group g = chosen;
        Layout newLayout = layout;
        Layout newStill = still;
        Layout newSimple = simple;
        if (g == null) {
            newLayout = Layout.EMPTY;
            newStill = null;
            newSimple = null;
            lastNear = List.of();
            lastFar = List.of();
            lastSimple = List.of();
        } else {
            boolean nearChanged = false;
            if (anyNear || lastNear.isEmpty()) {
                List<Built> lines = build(g, s, now, Kind.FULL);
                watch(lines, now);
                if (!sameLines(lines, lastNear)) {
                    lastNear = lines;
                    nearChanged = true;
                }
            }
            long moving = moving(lastNear, now);
            boolean wasSplit = split;
            // Le partage ne se revoit que si les lignes ou celles qui bougent ont changé (rien à refaire à chaque image)
            if (nearChanged || moving != lastMoving || chosenChanged) {
                split = decideSplit(s, moving);
            }
            boolean partitionChanged = moving != lastMoving || split != wasSplit;
            lastMoving = moving;
            if (nearChanged || partitionChanged || newLayout == Layout.EMPTY) {
                newLayout = layout(lastNear, moving);
            }
            if (!g.animated()) {
                newStill = null;
                lastFar = List.of();
            } else if (anyFar) {
                List<Built> lines = build(g, s, now, Kind.STILL);
                if (!sameLines(lines, lastFar) || partitionChanged || still == null) {
                    lastFar = lines;
                    newStill = layout(lines, moving);
                }
            }
            if (!anySimple) {
                newSimple = null;
                lastSimple = List.of();
            } else {
                List<Built> lines = build(g, s, now, Kind.SIMPLE);
                if (newSimple == null || !sameLines(lines, lastSimple)) {
                    lastSimple = lines;
                    newSimple = new Layout(text(rows(lines, -1L)), 0, null, 0);
                }
            }
        }
        group = g == null ? "" : g.name();
        if (newLayout != layout || newStill != still || newSimple != simple || lodChanged || stateChanged) {
            synchronized (this) {
                layout = newLayout;
                still = newStill;
                simple = newSimple;
                if (newLayout.extra() != null || (newStill != null && newStill.extra() != null)) {
                    extraEver = true;
                }
            }
            syncAll();
        }
        tags.stats.refresh(System.nanoTime() - start);
    }

    /** Mêmes lignes et mêmes composants, dans le même ordre : une ligne inchangée garde son composant (aucun envoi). */
    private static boolean sameLines(List<Built> a, List<Built> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i).text() != b.get(i).text() || a.get(i).line() != b.get(i).line()) {
                return false;
            }
        }
        return true;
    }

    /** Note les changements de chaque ligne (version proche). */
    private void watch(List<Built> lines, long now) {
        for (Built b : lines) {
            Component before = motionSeen.put(b.line(), b.text());
            if (before != b.text()) {
                long[] m = motion.computeIfAbsent(b.line(), k -> new long[]{Long.MIN_VALUE / 2, Long.MIN_VALUE / 2});
                if (before != null) {
                    m[1] = m[0];
                    m[0] = now;
                }
            }
        }
    }

    /** Lignes qui bougent (bit par position) : {phase}, ou deux changements dans la fenêtre. */
    private long moving(List<Built> lines, long now) {
        long bits = 0;
        for (int i = 0; i < lines.size() && i < 64; i++) {
            Line line = lines.get(i).line();
            long[] m = motion.get(line);
            if (line.hasPhase() || (m != null && now - m[1] <= MOTION_WINDOW)) {
                bits |= 1L << i;
            }
        }
        return bits;
    }

    /**
     * Second affichage ou non : seulement s'il y a des lignes fixes à côté de lignes qui bougent, et que les lignes
     * fixes pèsent assez lourd ({@code network.split-min-bytes}) pour valoir un affichage de plus (ses mises à jour
     * d'état comptent double). Il reste en place tant qu'elles pèsent au moins la moitié du seuil.
     */
    private boolean decideSplit(Settings s, long moving) {
        int n = Math.min(64, lastNear.size());
        long all = n == 64 ? -1L : (1L << n) - 1;
        if (s.splitMinBytes <= 0 || s.background != 0 || moving == 0 || (moving & all) == all) {
            return false;
        }
        Wire.Text fixed = text(rows(lastNear, ~moving));
        return fixed.bytes() >= (split ? s.splitMinBytes / 2 : s.splitMinBytes);
    }

    /** Textes des affichages pour ces lignes, selon le partage du moment. */
    private Layout layout(List<Built> lines, long moving) {
        if (!split) {
            List<Component> all = new ArrayList<>(lines.size());
            for (Built b : lines) {
                all.add(b.text());
            }
            return new Layout(text(all), 0, null, 0);
        }
        // Partage par ligne de la config : la version immobile peut avoir moins de lignes
        Map<Line, Boolean> moves = new IdentityHashMap<>();
        for (int i = 0; i < lastNear.size() && i < 64; i++) {
            moves.put(lastNear.get(i).line(), (moving & (1L << i)) != 0);
        }
        long bits = 0;
        for (int i = 0; i < lines.size() && i < 64; i++) {
            if (Boolean.TRUE.equals(moves.get(lines.get(i).line()))) {
                bits |= 1L << i;
            }
        }
        int n = lines.size();
        long all = n >= 64 ? -1L : (1L << n) - 1;
        if (bits == 0 || (bits & all) == all) {
            return new Layout(text(rows(lines, all)), 0, null, 0);
        }
        return new Layout(text(rows(lines, ~bits)), below(~bits, n), text(rows(lines, bits)), below(bits, n));
    }

    /** Lignes choisies (bits), de la plus haute à la plus basse choisie, les autres laissées vides entre elles. */
    private static List<Component> rows(List<Built> lines, long bits) {
        int first = -1;
        int last = -1;
        for (int i = 0; i < lines.size() && i < 64; i++) {
            if ((bits & (1L << i)) != 0) {
                if (first < 0) {
                    first = i;
                }
                last = i;
            }
        }
        if (first < 0) {
            return List.of();
        }
        List<Component> out = new ArrayList<>(last - first + 1);
        for (int i = first; i <= last; i++) {
            out.add((bits & (1L << i)) != 0 ? lines.get(i).text() : Component.empty());
        }
        return out;
    }

    /** Nombre de lignes sous la plus basse des lignes choisies. */
    private static int below(long bits, int n) {
        for (int i = Math.min(n, 64) - 1; i >= 0; i--) {
            if ((bits & (1L << i)) != 0) {
                return n - 1 - i;
            }
        }
        return 0;
    }

    /** Texte pour le fil, mis en cache (les phases d'un dégradé et les mêmes lignes reviennent). */
    private Wire.Text text(List<Component> rows) {
        Rows key = new Rows(rows.toArray(new Component[0]));
        Wire.Text t = wire.get(key);
        if (t == null) {
            if (wire.size() >= 256) {
                wire.clear();
            }
            t = Wire.join(rows);
            wire.put(key, t);
        }
        return t;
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
    private List<Built> build(Compiled.Group g, Settings s, long now, Kind kind) {
        List<Built> out = new ArrayList<>();
        boolean fighting = kind == Kind.SIMPLE && "oui".equals(read(FIGHTING, s, now).compared());
        List<Compiled.Block> blocks = g.blocks();
        for (int b = blocks.size() - 1; b >= 0; b--) {
            Compiled.Block block = blocks.get(b);
            if (block.condition() != null) {
                String value = read(block.conditionToken(), s, now).compared();
                if (block.condition().values().contains(value) == block.condition().negate()) {
                    continue;
                }
            }
            for (Line line : kind != Kind.SIMPLE ? block.lines() : fighting ? block.simpleCombat() : block.simple()) {
                Line used = kind != Kind.FULL && line.still() != null ? line.still() : line;
                Component c = render(used, s, now);
                if (blank.size() > 256) {
                    blank.clear();
                }
                if (s.removeEmptyLines && blank.computeIfAbsent(c, x -> Format.plain(x).isBlank())) {
                    continue;
                }
                out.add(new Built(line, c));
            }
        }
        return out;
    }

    private Component render(Line line, Settings s, long now) {
        List<Object> parts = line.parts();
        String[] got = new String[parts.size()];
        for (int i = 0; i < got.length; i++) {
            if (parts.get(i) instanceof Line.Token t) {
                got[i] = read(t, s, now).value;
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
            if (parts.get(i) instanceof Line.Token t && t.text().equals(got[i])) {
                Variables.invalide(b, t.text()); // elle est revenue telle qu'elle est écrite : elle n'a pas de valeur
            } else {
                b.append(got[i] != null ? got[i] : (String) parts.get(i));
            }
        }
        String raw = line.hasPhase() ? Line.withPhase(b.toString(), now) : b.toString();
        if (raw.equals(lastRaw.get(line))) {
            return lastComponent.get(line);
        }
        // Mise en forme partagée par tous les pseudos : les phases d'un dégradé et les images d'un titre animé
        // reviennent, et le même texte rend le même composant (les caches par identité plus bas le retrouvent)
        Component c = Format.parse(raw);
        lastRaw.put(line, raw);
        lastComponent.put(line, c);
        return c;
    }

    /** Un placeholder, relu quand sa durée de vie est passée, sa valeur remplacée selon {@code replacements}. */
    private Cached read(Line.Token t, Settings s, long now) {
        Cached c = values.get(t.key());
        if (c != null && now < c.expires) {
            return c;
        }
        String raw = tags.papi().apply(player, t.text());
        Map<String, String> replace = s.replacements.get(t.key());
        if (c == null || !c.raw.equals(raw) || c.replace != replace) {
            Cached fresh = new Cached(raw, replace);
            if (c == null || !c.value.equals(fresh.value)) {
                valueVersion++;
            }
            c = fresh;
            values.put(t.key(), c);
        }
        c.expires = now + s.placeholderIntervals.getOrDefault(t.key(), s.placeholderTtl);
        return c;
    }

    /** Après un rechargement : tout est relu au prochain passage. */
    void forget() {
        nextText = 0;
        tags.onOwnerThread(this, () -> {
            values.clear();
            lastRaw.clear();
            lastComponent.clear();
            lineVersion.clear();
            blank.clear();
            motionSeen.clear();
            motion.clear();
            wire.clear();
            lastNear = List.of();
            lastFar = List.of();
            lastSimple = List.of();
            simple = null;
            lastMoving = 0;
            split = false;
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

    /** Distance au joueur qui regarde (depuis un autre fil que celui du porteur). */
    double distance(Viewer v) {
        return distance(v, new Location(null, 0, 0, 0));
    }

    private double distance(Viewer v, Location into) {
        Location l = v.player.getLocation(into);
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
                v.link.run(() -> Packets.send(v.link.user, false, Packets.pose(entityId, crouching)));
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
        boolean now = !Bukkit.isPrimaryThread();
        for (Viewer v : viewers.values()) {
            v.link.request(v, now);
        }
    }

    /**
     * Demande une mise à jour de ce client ; une seule attend à la fois. Depuis le fil principal, elle part à la fin du
     * tick avec toutes celles du même joueur ; d'ailleurs (touche, paquets), tout de suite.
     */
    void sync(Viewer v) {
        v.link.request(v, !Bukkit.isPrimaryThread());
    }

    /**
     * Met le client à jour d'après l'état du moment (fil réseau du joueur). {@code inBundle} : appelé juste après
     * l'apparition du porteur, dans le lot du serveur (pas de délimiteurs en plus, envoi immédiat) ; sinon les paquets
     * sont seulement écrits, l'envoi est fait par la file du joueur. Rend vrai si quelque chose a été écrit.
     */
    boolean syncNow(Viewer v, boolean inBundle) {
        PacketWrapper<?>[] packets;
        boolean bundle;
        synchronized (this) {
            if (viewers.get(v.id) != v) {
                return false;
            }
            Link link = v.link;
            boolean want = !removed && !hidden && (!v.self || (showOwn && cameraSelf))
                    && (v.self || !link.simple || !v.cut && !v.obscured);
            if (!want) {
                int[] ids = spawned(v);
                if (ids.length == 0) {
                    return false;
                }
                v.main.reset();
                v.extra.reset();
                packets = new PacketWrapper<?>[]{Packets.destroy(ids)};
                bundle = false;
            } else {
                packets = changes(v, link);
                if (packets == null) {
                    return false;
                }
                bundle = packets.length > 1 && packets[packets.length - 1] instanceof WrapperPlayServerSetPassengers;
            }
        }
        // Écrit hors du verrou : les envois à ce client ne partent que de son fil réseau, dans l'ordre des décisions
        // (un retrait décidé ailleurs, au départ du porteur, passe derrière dans ce même fil)
        User user = v.link.user;
        if (inBundle) {
            Packets.send(user, false, packets);
        } else {
            Packets.write(user, bundle, packets);
        }
        tags.stats.packets(packets.length);
        return true;
    }

    /** Ce que ce client doit recevoir pour être à jour (sous le verrou) ; null si rien. */
    private PacketWrapper<?>[] changes(Viewer v, Link link) {
        Compiled compiled = tags.compiled();
        Settings s = compiled.settings();
        Layout l = link.simple && simple != null ? simple : v.far && still != null ? still : layout;
        boolean shadow = link.simple ? s.simpleShadow : s.shadow;
        byte opacity;
        boolean seeThrough;
        if (shift) {
            opacity = s.sneakOpacity;
            seeThrough = false;
        } else if (link.simple) {
            opacity = -1;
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
        float ty = s.height * sc + link.seat;
        int render = compiled.render();
        boolean mainBefore = v.main.spawned;
        boolean extraBefore = v.extra.spawned;
        // Les textes des deux affichages partent ensemble ou attendent ensemble : une ligne qui change d'affichage ne
        // se voit jamais deux fois ni nulle part. Une apparition ou un changement d'affichages part toujours.
        boolean structure = !mainBefore || (l.extra() != null) != extraBefore;
        int changed = changedBytes(v.main, l.main(), render) + (l.extra() == null ? 0 : changedBytes(v.extra, l.extra(), render));
        boolean hold = false;
        if (changed > 0) {
            if (structure) {
                link.spend(changed);
            } else if (!link.allow(changed, s.maxBytesPerSecond)) {
                hold = true;
                link.hold(v);
                tags.stats.held();
            }
            if (!hold) {
                tags.stats.bytes(changed);
            }
        }
        List<PacketWrapper<?>> out = new ArrayList<>(5);
        display(v.main, displayId, displayUuid, l.main(), ty + l.mainShift() * LINE * sc, opacity, seeThrough, shadow, sc, s,
                render, hold, out);
        if (l.extra() != null) {
            display(v.extra, extraId, extraUuid, l.extra(), ty + l.extraShift() * LINE * sc, opacity, seeThrough, shadow, sc,
                    s, render, hold, out);
        } else if (v.extra.spawned) {
            v.extra.reset();
            out.add(Packets.destroy(extraId));
        }
        boolean moved = v.main.spawned != mainBefore || v.extra.spawned != extraBefore;
        if (moved) {
            out.add(Packets.passengers(entityId, v.base, spawned(v)));
        }
        return out.isEmpty() ? null : out.toArray(new PacketWrapper<?>[0]);
    }

    /** Octets du texte à envoyer à cet affichage (0 : déjà là chez le client). */
    private static int changedBytes(Viewer.Sent d, Wire.Text text, int render) {
        if (!d.spawned || d.render != render || d.text == null) {
            return text.bytes();
        }
        if (text == d.text) {
            return 0;
        }
        if (text.component().equals(d.text.component())) {
            d.text = text;
            return 0;
        }
        return text.bytes();
    }

    /**
     * Un affichage chez ce client : apparition complète, ou seulement les entrées qui ont changé. {@code hold} : le texte,
     * la hauteur et la taille attendent le créneau suivant (plafond d'octets), l'opacité part quand même.
     */
    private void display(Viewer.Sent d, int id, UUID uuid, Wire.Text text, float translation, byte opacity,
                         boolean seeThrough, boolean shadow, float sc, Settings s, int render, boolean hold, List<PacketWrapper<?>> out) {
        boolean full = !d.spawned || d.render != render;
        List<EntityData<?>> data = new ArrayList<>(9);
        if (full || !hold) {
            if (full || Math.abs(translation - d.translation) > 1e-5f) {
                data.add(Packets.translation(translation));
            }
            if (full || Math.abs(sc - d.scale) > 1e-5f) {
                data.add(Packets.scale(sc));
            }
            if (full) {
                data.add(Packets.billboard(s.billboard));
                data.add(Packets.viewRange(s.viewRange));
                data.add(Packets.lineWidth(s.lineWidth));
                data.add(Packets.background(s.background));
            }
            if (full || text != d.text) {
                data.add(Packets.text(text));
            }
            // Un texte qui se penche avec le regard sort de cette boîte : sa taille n'est donnée qu'à celui qui reste droit
            if (s.billboard <= 1) {
                float width = roundUp(text.width() * PIXEL * sc, 1f);
                float height = roundUp(translation + text.lines() * LINE * sc, 0.5f);
                if (full || width != d.width || height != d.height) {
                    data.add(Packets.width(width));
                    data.add(Packets.height(height));
                    d.width = width;
                    d.height = height;
                }
            }
            d.text = text;
            d.scale = sc;
            d.translation = translation;
            d.render = render;
        }
        if (full || opacity != d.opacity) {
            data.add(Packets.opacity(opacity));
        }
        if (full || seeThrough != d.seeThrough || shadow != d.shadow) {
            data.add(Packets.style(shadow, seeThrough));
        }
        d.shadow = shadow;
        d.opacity = opacity;
        d.seeThrough = seeThrough;
        if (!d.spawned) {
            d.spawned = true;
            // Sa place de l'instant : celle du dernier passage est encore l'ancienne quand il vient d'être téléporté
            Location at = player.getLocation();
            out.add(Packets.spawn(id, uuid, at.getX(), at.getY() + 1.8 * sc + translation, at.getZ()));
            out.add(Packets.metadata(id, data));
        } else if (!data.isEmpty()) {
            out.add(Packets.metadata(id, data));
        }
    }

    /** Arrondi au pas du dessus : un titre animé qui change un peu de longueur ne renvoie pas sa taille. */
    static float roundUp(float value, float step) {
        return Math.max(step, (float) Math.ceil(value / step) * step);
    }

    /** Nos affichages présents chez ce client (sous le verrou). */
    int[] spawned(Viewer v) {
        if (v.main.spawned && v.extra.spawned) {
            return new int[]{displayId, extraId};
        }
        if (v.main.spawned) {
            return new int[]{displayId};
        }
        return v.extra.spawned ? new int[]{extraId} : Viewer.NONE;
    }

    /** Nos identifiants à détruire avec le porteur (le second s'il a déjà existé). */
    int[] ids() {
        return extraEver ? new int[]{displayId, extraId} : new int[]{displayId};
    }

    /** Retire nos affichages de chez ce joueur, dans son fil réseau ; rien si un envoi plus récent les y a déjà remplacés. */
    void drop(Viewer v) {
        v.link.run(() -> {
            int[] ids;
            synchronized (this) {
                Viewer latest = viewers.get(v.id);
                if (latest != null && latest != v && latest.main.spawned) {
                    return;
                }
                ids = spawned(v);
                v.main.reset();
                v.extra.reset();
            }
            if (ids.length > 0) {
                Packets.send(v.link.user, false, Packets.destroy(ids));
            }
        });
    }

    /** Retire les affichages chez tout le monde (départ du porteur, arrêt du plugin). */
    void removeAll() {
        synchronized (this) {
            removed = true;
            for (Viewer v : viewers.values()) {
                int[] ids = spawned(v);
                v.main.reset();
                v.extra.reset();
                if (ids.length > 0) {
                    Packets.send(v.link.user, false, Packets.destroy(ids));
                }
            }
            viewers.clear();
        }
    }

    /** État pour /shnametags debug. */
    public record Debug(String group, boolean hidden, boolean shift, float scale, boolean showOwn, String lines,
                        List<Seen> viewers, long ticksSinceRefresh, String thread, int mainBytes, int extraBytes) {
        public record Seen(String name, boolean far, boolean obscured, boolean simple) {
        }
    }

    public Debug debug() {
        List<Debug.Seen> seen = new ArrayList<>();
        for (Viewer v : viewers.values()) {
            if (!v.self) {
                seen.add(new Debug.Seen(v.player.getName(), v.link.simple ? v.cut : v.far, v.obscured, v.link.simple));
            }
        }
        Layout l = layout;
        String lines = Format.plain(l.main().component()).replace("\n", " | ");
        if (l.extra() != null) {
            lines += " + " + Format.plain(l.extra().component()).replace("\n", " | ");
        }
        return new Debug(group, hidden, shift, scale, showOwn, lines, seen, tags.now() - lastTick, lastThread,
                l.main().bytes(), l.extra() == null ? 0 : l.extra().bytes());
    }

    @Override
    public String toString() {
        return ownerName + Arrays.toString(new int[]{displayId, extraId});
    }
}
