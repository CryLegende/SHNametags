package org.Cry_Legende.sHNametags.config;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Réglages lus dans {@code config.yml}, figés : un rechargement en construit d'autres et les met en place d'un coup.
 * Les erreurs de valeur ne bloquent rien : la valeur par défaut est gardée et la raison va dans {@link #warnings}.
 */
public final class Settings {

    /** Ce que deviennent les pseudos derrière un mur. */
    public enum Walls { DIMMED, HIDDEN, VISIBLE }

    /** Condition d'un bloc : valeur d'un placeholder dans (ou hors de) une liste de valeurs. */
    public record Condition(String placeholder, Set<String> values, boolean negate) {
    }

    /** Lignes affichées ensemble, avec leur condition (null : toujours). */
    public record Block(List<String> lines, Condition condition) {
    }

    /** Groupe : permission de choix (vide : tout le monde) et blocs, du bas vers le haut. */
    public record Group(String name, String permission, List<Block> blocks) {
    }

    public final List<String> warnings = new ArrayList<>();

    public List<Group> groups = List.of();
    /** Placeholder exact (minuscules) → valeur reçue (minuscules, sans codes couleur) → texte affiché. */
    public Map<String, Map<String, String>> replacements = Map.of();

    public float height = 0.32f;
    public boolean shadow = true;
    public int background = 0;
    public byte billboard = 1;
    public float viewRange = 60f;
    public int lineWidth = 1000;
    public boolean followScale = true;
    public boolean removeEmptyLines = true;

    public boolean showOwnDefault = true;
    /** Le même choix de départ pour un joueur Bedrock, qui verrait son pseudo au-dessus de lui même en première personne. */
    public boolean showOwnBedrock = false;
    /** Mondes de combat (noms exacts) pour %shnametags_zone_combat%. */
    public Set<String> combatWorlds = Set.of();
    /** Les régions au PvP autorisé comptent aussi comme zones de combat. */
    public boolean combatPvpRegions = true;
    public byte sneakOpacity = 70;
    public boolean instantPose = true;
    public Walls walls = Walls.DIMMED;
    public byte wallOpacity = 55;
    public double wallMaxDistance = 48;
    public int wallInterval = 5;
    /** Rayons lancés au plus à chaque tick, tous pseudos confondus : une foule se les partage. */
    public int wallRaysPerTick = 1000;
    /** Blocs au travers desquels on voit (verre, barrière…) : le pseudo derrière eux reste normal. */
    public Set<Material> seeThroughBlocks = Set.of();
    public Set<String> hiddenWorlds = Set.of();

    public int interval = 2;
    public int placeholderTtl = 5;
    /** Groupe du joueur relu toutes les N ticks (permissions : un changement de grade se voit au plus tard après). */
    public int groupTtl = 100;
    /** Placeholder exact (minuscules) → durée de vie de sa valeur (ticks). */
    public Map<String, Integer> placeholderIntervals = Map.of();
    public boolean distanceEnabled = true;
    public double near = 24;
    public double far = 96;
    public int maxInterval = 100;
    public double curve = 2;
    public boolean lodEnabled = true;
    public double lodDistance = 16;
    public double lodHysteresis = 2;
    /** Placeholder animé (texte exact) → son équivalent immobile. */
    public Map<String, String> still = Map.of();

    /** Pseudo simple (joueur qui a réduit ses effets visuels) : distance au-delà de laquelle il n'en voit plus, en blocs. */
    public double simpleDistance = 24;
    public boolean simpleShadow = false;
    /** Lignes qu'il ne reçoit pas : celles qui contiennent un de ces textes. */
    public List<String> simpleHidden = List.of();
    /** Parmi elles, celles qui reviennent quand le porteur est dans une zone de combat. */
    public List<String> simpleCombat = List.of();

    /** Octets de texte par seconde vers un même joueur (0 : sans plafond). */
    public int maxBytesPerSecond = 48000;
    /** Poids minimal des lignes fixes pour un second affichage (0 : jamais). */
    public int splitMinBytes = 64;

    public static Settings load(ConfigurationSection c) {
        Settings s = new Settings();
        s.groups = groups(c.getConfigurationSection("groups"), s.warnings);
        s.replacements = replacements(c.getConfigurationSection("replacements"));

        s.height = (float) c.getDouble("render.height", s.height);
        s.shadow = c.getBoolean("render.shadow", s.shadow);
        s.background = color(c.getString("render.background", "#00000000"), s.warnings);
        s.billboard = billboard(c.getString("render.billboard", "VERTICAL"), s.warnings);
        s.viewRange = (float) c.getDouble("render.view-range", s.viewRange);
        s.lineWidth = Math.max(1, c.getInt("render.line-width", s.lineWidth));
        s.followScale = c.getBoolean("render.follow-scale", s.followScale);
        s.removeEmptyLines = c.getBoolean("render.remove-empty-lines", s.removeEmptyLines);

        s.combatWorlds = Set.copyOf(c.getStringList("combat.worlds"));
        s.combatPvpRegions = c.getBoolean("combat.pvp-regions", s.combatPvpRegions);

        s.showOwnDefault = c.getBoolean("visibility.show-own-default", s.showOwnDefault);
        s.showOwnBedrock = c.getBoolean("visibility.show-own-bedrock", s.showOwnBedrock);
        s.sneakOpacity = opacity(c.getInt("visibility.sneak.opacity", 70));
        s.instantPose = c.getBoolean("visibility.sneak.instant-pose", s.instantPose);
        String mode = c.getString("visibility.walls.mode", "DIMMED").trim().toUpperCase(Locale.ROOT);
        try {
            s.walls = Walls.valueOf(mode);
        } catch (IllegalArgumentException e) {
            s.warnings.add("visibility.walls.mode: " + mode + " inconnu (DIMMED, HIDDEN, VISIBLE), DIMMED gardé");
        }
        s.wallOpacity = opacity(c.getInt("visibility.walls.opacity", 55));
        s.wallMaxDistance = Math.max(0, c.getDouble("visibility.walls.max-distance", s.wallMaxDistance));
        s.wallInterval = Math.max(1, c.getInt("visibility.walls.check-interval", s.wallInterval));
        s.wallRaysPerTick = Math.max(1, c.getInt("visibility.walls.max-rays-per-tick", s.wallRaysPerTick));
        s.seeThroughBlocks = BlockNames.parse(c.getStringList("visibility.walls.see-through-blocks"), Settings::blockGroup,
                "visibility.walls.see-through-blocks", s.warnings);
        s.hiddenWorlds = Set.copyOf(c.getStringList("visibility.walls.hidden-worlds"));

        s.interval = Math.max(1, c.getInt("refresh.interval", s.interval));
        s.placeholderTtl = Math.max(1, c.getInt("refresh.placeholders", s.placeholderTtl));
        s.groupTtl = Math.max(1, c.getInt("refresh.group", s.groupTtl));
        Map<String, Integer> rates = new LinkedHashMap<>();
        ConfigurationSection r = c.getConfigurationSection("refresh.placeholder-intervals");
        if (r != null) {
            for (String key : r.getKeys(false)) {
                rates.put(key.toLowerCase(Locale.ROOT), Math.max(1, r.getInt(key)));
            }
        }
        s.placeholderIntervals = Map.copyOf(rates);
        s.distanceEnabled = c.getBoolean("refresh.distance.enabled", s.distanceEnabled);
        s.near = c.getDouble("refresh.distance.near", s.near);
        s.far = Math.max(s.near + 1, c.getDouble("refresh.distance.far", s.far));
        s.maxInterval = Math.max(s.interval, c.getInt("refresh.distance.max-interval", s.maxInterval));
        s.curve = Math.max(0.1, c.getDouble("refresh.distance.curve", s.curve));
        s.lodEnabled = c.getBoolean("refresh.animation-lod.enabled", s.lodEnabled);
        s.lodDistance = Math.max(0, c.getDouble("refresh.animation-lod.distance", s.lodDistance));
        s.lodHysteresis = Math.max(0, c.getDouble("refresh.animation-lod.hysteresis", s.lodHysteresis));
        Map<String, String> still = new LinkedHashMap<>();
        ConfigurationSection st = c.getConfigurationSection("refresh.animation-lod.still-placeholders");
        if (st != null) {
            for (String key : st.getKeys(false)) {
                String value = st.getString(key);
                if (value != null && key.length() > 2 && key.startsWith("%") && key.endsWith("%")) {
                    still.put(key, value);
                } else {
                    s.warnings.add("refresh.animation-lod.still-placeholders." + key + " : placeholder %…% attendu, ignoré");
                }
            }
        }
        s.still = Map.copyOf(still);

        s.simpleDistance = Math.max(0, c.getDouble("simple.distance", s.simpleDistance));
        s.simpleShadow = c.getBoolean("simple.shadow", s.simpleShadow);
        s.simpleHidden = c.getStringList("simple.hidden-lines").stream().filter(t -> !t.isBlank()).toList();
        s.simpleCombat = c.getStringList("simple.combat-lines").stream().filter(t -> !t.isBlank()).toList();

        s.maxBytesPerSecond = Math.max(0, c.getInt("network.max-bytes-per-second", s.maxBytesPerSecond));
        s.splitMinBytes = Math.max(0, c.getInt("network.split-min-bytes", s.splitMinBytes));
        return s;
    }

    private static List<Group> groups(ConfigurationSection section, List<String> warnings) {
        List<Group> out = new ArrayList<>();
        if (section == null) {
            warnings.add("groups : aucune section, aucun pseudo affiché");
            return out;
        }
        for (String name : section.getKeys(false)) {
            ConfigurationSection g = section.getConfigurationSection(name);
            if (g == null) {
                continue;
            }
            List<Block> blocks = new ArrayList<>();
            List<?> raw = g.getList("blocks");
            if (raw != null) {
                int i = 0;
                for (Object o : raw) {
                    i++;
                    if (!(o instanceof Map<?, ?> map)) {
                        warnings.add("groups." + name + ".blocks[" + i + "] : bloc illisible, ignoré");
                        continue;
                    }
                    List<String> lines = new ArrayList<>();
                    if (map.get("lines") instanceof List<?> l) {
                        for (Object line : l) {
                            lines.add(line == null ? "" : String.valueOf(line));
                        }
                    }
                    Condition condition = null;
                    if (map.get("if") instanceof Map<?, ?> cond) {
                        condition = condition(cond, "groups." + name + ".blocks[" + i + "].if", warnings);
                    }
                    blocks.add(new Block(List.copyOf(lines), condition));
                }
            }
            out.add(new Group(name, g.getString("permission", "").trim(), List.copyOf(blocks)));
        }
        return List.copyOf(out);
    }

    private static Condition condition(Map<?, ?> map, String path, List<String> warnings) {
        Object placeholder = map.get("placeholder");
        if (placeholder == null) {
            warnings.add(path + " : placeholder manquant, condition ignorée");
            return null;
        }
        for (String key : List.of("equals", "in", "not-equals", "not-in")) {
            Object v = map.get(key);
            if (v == null) {
                continue;
            }
            Set<String> values = new LinkedHashSet<>();
            if (v instanceof List<?> list) {
                for (Object o : list) {
                    values.add(normalize(String.valueOf(o)));
                }
            } else {
                values.add(normalize(String.valueOf(v)));
            }
            return new Condition(String.valueOf(placeholder), Set.copyOf(values), key.startsWith("not-"));
        }
        warnings.add(path + " : equals, in, not-equals ou not-in attendu, condition ignorée");
        return null;
    }

    private static Map<String, Map<String, String>> replacements(ConfigurationSection section) {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        if (section == null) {
            return out;
        }
        for (String placeholder : section.getKeys(false)) {
            ConfigurationSection values = section.getConfigurationSection(placeholder);
            if (values == null) {
                continue;
            }
            Map<String, String> map = new LinkedHashMap<>();
            for (String value : values.getKeys(false)) {
                map.put(normalize(value), values.getString(value, ""));
            }
            out.put(placeholder.toLowerCase(Locale.ROOT), Map.copyOf(map));
        }
        return Map.copyOf(out);
    }

    /** Valeur comparée : sans codes couleur, sans espaces autour, en minuscules. */
    public static String normalize(String value) {
        StringBuilder b = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if ((ch == '&' || ch == '§') && i + 1 < value.length()
                    && "0123456789abcdefklmnorxABCDEFKLMNORX".indexOf(value.charAt(i + 1)) >= 0) {
                i++;
                continue;
            }
            b.append(ch);
        }
        return b.toString().trim().toLowerCase(Locale.ROOT);
    }

    /** Blocs d'un groupe du jeu ({@code minecraft:impermeable}), {@code null} s'il n'existe pas. */
    private static Collection<Material> blockGroup(String name) {
        NamespacedKey key = NamespacedKey.fromString(name);
        Tag<Material> tag = key == null ? null : Bukkit.getTag(Tag.REGISTRY_BLOCKS, key, Material.class);
        return tag == null ? null : tag.getValues();
    }

    /** Opacité de 0 à 255 (255 : opaque) en octet du client (-1 : opaque). */
    static byte opacity(int value) {
        return (byte) Math.max(0, Math.min(255, value));
    }

    private static int color(String text, List<String> warnings) {
        String t = text.trim();
        if (t.startsWith("#")) {
            t = t.substring(1);
        }
        try {
            if (t.length() == 6) {
                return 0xFF000000 | Integer.parseInt(t, 16);
            }
            if (t.length() == 8) {
                return (int) Long.parseLong(t, 16);
            }
        } catch (NumberFormatException ignored) {
            // message plus bas
        }
        warnings.add("render.background : " + text + " n'est pas une couleur #AARRGGBB, aucun fond");
        return 0;
    }

    private static byte billboard(String text, List<String> warnings) {
        return switch (text.trim().toUpperCase(Locale.ROOT)) {
            case "FIXED" -> 0;
            case "VERTICAL" -> 1;
            case "HORIZONTAL" -> 2;
            case "CENTER" -> 3;
            default -> {
                warnings.add("render.billboard : " + text + " inconnu (FIXED, VERTICAL, HORIZONTAL, CENTER), VERTICAL gardé");
                yield 1;
            }
        };
    }
}
