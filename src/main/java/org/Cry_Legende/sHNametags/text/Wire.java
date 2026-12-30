package org.Cry_Legende.sHNametags.text;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Texte d'un affichage sous sa forme la plus courte sur le fil, au rendu identique dans le jeu.
 * <ul>
 *   <li>Le texte est mis à plat en morceaux de style complet ; les morceaux voisins de même rendu sont fusionnés (un
 *   retour à la ligne va avec n'importe quel style, une espace avec tout style de même graisse sans souligné ni barré),
 *   le blanc par défaut n'est pas écrit.</li>
 *   <li>Les 16 couleurs et les styles du jeu passent en codes {@code §} dans le texte même (le client les applique
 *   dans tout texte, 3 octets au lieu d'un composant d'une trentaine) ; une couleur hexadécimale (dégradés) ouvre un
 *   composant, dont le texte reprend des codes ensuite.</li>
 *   <li>Une police ou une couleur d'ombre, un composant autre que du texte (traduction, touche, objet) : le composant
 *   d'origine part tel quel, fusionné ({@link Component#compact()}).</li>
 * </ul>
 * La taille rendue est celle du texte en NBT, comme l'écrit PacketEvents (plafond d'octets par joueur, debug).
 */
public final class Wire {

    /**
     * Texte prêt à l'envoi et sa taille sur le fil, en octets. {@code nbt} : le texte déjà écrit en NBT réseau, envoyé
     * tel quel à chaque joueur (sans le remettre en NBT pour chacun) ; null pour un texte de repli. {@code lines} et
     * {@code width} : sa taille à l'écran, en lignes et en pixels du jeu, comptée large.
     */
    public record Text(Component component, int bytes, byte[] nbt, int lines, int width) {
        public static final Text EMPTY = new Text(Component.empty(), 3, new byte[]{8, 0, 0});

        Text(Component component, int bytes, byte[] nbt) {
            this(component, bytes, nbt, 0, 0);
        }

        Text sized(int lines, int width) {
            return new Text(component, bytes, nbt, lines, width);
        }
    }

    private static final JoinConfiguration NEWLINES = JoinConfiguration.newlines();
    private static final int WHITE = 0xFFFFFF;
    /** Couleurs des codes §0 à §f. */
    private static final int[] LEGACY = {0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final char[] HEX_UPPER = "0123456789ABCDEF".toCharArray();
    /** Bits des styles, dans l'ordre de leurs codes (§k à §o) et de leurs noms. */
    private static final TextDecoration[] DECORATIONS = {TextDecoration.OBFUSCATED, TextDecoration.BOLD,
            TextDecoration.STRIKETHROUGH, TextDecoration.UNDERLINED, TextDecoration.ITALIC};
    private static final char[] DECORATION_CODES = {'k', 'l', 'm', 'n', 'o'};
    private static final int OBFUSCATED = 1;
    private static final int BOLD = 1 << 1;
    private static final int STRIKE = 1 << 2;
    private static final int UNDERLINE = 1 << 3;

    private Wire() {
    }

    /** Lignes de haut en bas ({@link Component#empty()} : ligne vide), réunies en un texte. */
    public static Text join(List<Component> lines) {
        if (lines.isEmpty()) {
            return Text.EMPTY;
        }
        List<Run> runs = new ArrayList<>();
        try {
            for (int i = 0; i < lines.size(); i++) {
                if (i > 0) {
                    runs.add(new Run("\n", WHITE, 0));
                }
                flatten(lines.get(i), WHITE, 0, runs);
            }
        } catch (Complex e) {
            Component c = Component.join(NEWLINES, lines).compact();
            return new Text(c, size(c), null).sized(lines.size(), widest(lines));
        }
        return encode(merge(runs)).sized(lines.size(), widest(lines));
    }

    /** Largeur de la plus longue ligne, jamais trop petite : la lettre la plus large, en gras, pour chacune. */
    private static int widest(List<Component> lines) {
        int max = 0;
        for (Component line : lines) {
            max = Math.max(max, Format.plain(line).codePoints().map(c -> c < 0x80 ? 7 : 10).sum());
        }
        return max;
    }

    // ----------------------------------------------------------------------------------------------- mise à plat

    /** Morceau de texte avec son style complet : couleur (blanc par défaut) et styles (bits). */
    static final class Run {
        final StringBuilder text;
        final int color;
        final int decorations;

        Run(String text, int color, int decorations) {
            this.text = new StringBuilder(text);
            this.color = color;
            this.decorations = decorations;
        }

        boolean sameLook(Run o) {
            return color == o.color && decorations == o.decorations;
        }
    }

    /** Composant hors de portée de l'encodage court. */
    private static final class Complex extends Exception {
        Complex() {
            super(null, null, false, false);
        }
    }

    private static void flatten(Component c, int parentColor, int parentDecorations, List<Run> out) throws Complex {
        if (!(c instanceof TextComponent t)) {
            throw new Complex();
        }
        Style s = c.style();
        if (s.font() != null || s.shadowColor() != null) {
            throw new Complex();
        }
        TextColor tc = s.color();
        int color = tc == null ? parentColor : tc.value();
        int decorations = parentDecorations;
        for (int i = 0; i < DECORATIONS.length; i++) {
            TextDecoration.State state = s.decoration(DECORATIONS[i]);
            if (state == TextDecoration.State.TRUE) {
                decorations |= 1 << i;
            } else if (state == TextDecoration.State.FALSE) {
                decorations &= ~(1 << i);
            }
        }
        String content = t.content();
        if (!content.isEmpty()) {
            out.add(new Run(content, color, decorations));
        }
        for (Component child : c.children()) {
            flatten(child, color, decorations, out);
        }
    }

    /** Fusion des morceaux voisins de même rendu ; retours à la ligne et espaces vont avec leur voisin. */
    static List<Run> merge(List<Run> runs) {
        List<Run> out = new ArrayList<>(runs.size());
        Run pending = null; // blancs en attente d'un voisin de droite
        for (Run r : runs) {
            if (pending != null) {
                if (blankFits(pending, r)) {
                    r.text.insert(0, pending.text);
                } else {
                    out.add(pending);
                }
                pending = null;
            }
            Run last = out.isEmpty() ? null : out.getLast();
            if (last != null && (last.sameLook(r) || blankFits(r, last))) {
                last.text.append(r.text);
            } else if (last == null && isBlank(r)) {
                pending = r;
            } else {
                out.add(r);
            }
        }
        if (pending != null) {
            out.add(pending);
        }
        return out;
    }

    private static boolean isBlank(Run r) {
        for (int i = 0; i < r.text.length(); i++) {
            char ch = r.text.charAt(i);
            if (ch != ' ' && ch != '\n') {
                return false;
            }
        }
        return true;
    }

    /**
     * Le morceau {@code blank} (espaces, retours à la ligne) se dessine pareil dans le style de {@code host} : un retour
     * à la ligne n'a pas de dessin ; une espace n'a que sa largeur (graisse) et les traits du souligné et du barré
     * (le brouillé est gardé égal, par prudence).
     */
    private static boolean blankFits(Run blank, Run host) {
        if (!isBlank(blank)) {
            return false;
        }
        if (blank.text.indexOf(" ") < 0) {
            return true;
        }
        int same = BOLD | OBFUSCATED;
        int lines = STRIKE | UNDERLINE;
        return (blank.decorations & same) == (host.decorations & same)
                && (blank.decorations & lines) == 0 && (host.decorations & lines) == 0;
    }

    // --------------------------------------------------------------------------------------------- encodage

    private static int legacy(int color) {
        for (int i = 0; i < LEGACY.length; i++) {
            if (LEGACY[i] == color) {
                return i;
            }
        }
        return -1;
    }

    /** Codes § qui mènent de {@code from} au style de {@code to}, ou null s'il en faut un composant. */
    private static String codes(int fromColor, int fromDecorations, Run to) {
        if (to.color == fromColor && (to.decorations & fromDecorations) == fromDecorations) {
            return decorationCodes(to.decorations & ~fromDecorations, "");
        }
        int index = legacy(to.color);
        if (index < 0) {
            return null;
        }
        return decorationCodes(to.decorations, "§" + HEX[index]);
    }

    private static String decorationCodes(int bits, String start) {
        if (bits == 0) {
            return start;
        }
        StringBuilder b = new StringBuilder(start);
        for (int i = 0; i < DECORATION_CODES.length; i++) {
            if ((bits & (1 << i)) != 0) {
                b.append('§').append(DECORATION_CODES[i]);
            }
        }
        return b.toString();
    }

    /**
     * Un composant racine et des enfants au besoin. Les enfants héritent du style de la racine : quelques racines sont
     * essayées (sans style, au style du premier morceau, aux styles portés par la plupart des morceaux en hexadécimal),
     * la plus courte est gardée.
     */
    private static Text encode(List<Run> runs) {
        if (runs.isEmpty()) {
            return Text.EMPTY;
        }
        Run first = runs.getFirst();
        int hex = 0;
        int[] counts = new int[DECORATIONS.length];
        for (Run r : runs) {
            if (legacy(r.color) < 0) {
                hex++;
                for (int i = 0; i < counts.length; i++) {
                    if ((r.decorations & (1 << i)) != 0) {
                        counts[i]++;
                    }
                }
            }
        }
        int most = 0;
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] * 2 > hex) {
                most |= 1 << i;
            }
        }
        int[][] roots = {{WHITE, 0}, {first.color, first.decorations}, {first.color, 0}, {WHITE, most}, {first.color, most}};
        Text best = null;
        for (int i = 0; i < roots.length; i++) {
            boolean seen = false;
            for (int j = 0; j < i; j++) {
                seen |= roots[j][0] == roots[i][0] && roots[j][1] == roots[i][1];
            }
            if (!seen) {
                Text t = encode(runs, roots[i][0], roots[i][1]);
                if (best == null || t.bytes() < best.bytes()) {
                    best = t;
                }
            }
        }
        byte[] nbt = nbt(best.component());
        return new Text(best.component(), nbt.length, nbt);
    }

    private static Text encode(List<Run> runs, int rootColor, int rootDecorations) {
        List<Segment> segments = new ArrayList<>();
        Segment current = new Segment(rootColor, rootDecorations);
        segments.add(current);
        for (Run r : runs) {
            String c = codes(current.color, current.decorations, r);
            if (c == null) {
                current = new Segment(r.color, r.decorations);
                segments.add(current);
            } else {
                current.text.append(c);
                current.color = r.color;
                current.decorations = r.decorations;
            }
            current.text.append(r.text);
        }
        Segment root = segments.getFirst();
        Style rootStyle = style(rootColor, rootDecorations, WHITE, 0);
        List<Component> children = new ArrayList<>(segments.size() - 1);
        int bytes = 1; // type du tag racine
        int childBytes = 0;
        for (int i = 1; i < segments.size(); i++) {
            Segment s = segments.get(i);
            Style st = style(s.baseColor, s.baseDecorations, rootColor, rootDecorations);
            children.add(Component.text(s.text.toString(), st));
            childBytes += compoundSize(s.text, st);
        }
        Component component = Component.text().content(root.text.toString()).style(rootStyle).append(children).build();
        if (children.isEmpty() && rootStyle.isEmpty()) {
            bytes += 2 + mutf8(root.text);
        } else {
            bytes += compoundSize(root.text, rootStyle) - 1; // la fin du composé est comptée plus bas
            if (!children.isEmpty()) {
                bytes += 1 + 2 + 5 + 1 + 4 + childBytes;
            }
            bytes += 1;
        }
        return new Text(component, bytes, null);
    }

    // ------------------------------------------------------------------------------------------- NBT réseau

    /**
     * Le texte en NBT réseau, comme PacketEvents l'écrirait : tag racine sans nom (chaîne seule si ni style ni enfant),
     * composé {text, color, styles, extra}.
     */
    static byte[] nbt(Component root) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            if (root.children().isEmpty() && !root.hasStyling()) {
                out.writeByte(8);
                out.writeUTF(((TextComponent) root).content());
            } else {
                out.writeByte(10);
                compound(root, out);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static void compound(Component c, DataOutputStream out) throws IOException {
        out.writeByte(8);
        out.writeUTF("text");
        out.writeUTF(((TextComponent) c).content());
        Style s = c.style();
        TextColor color = s.color();
        if (color != null) {
            out.writeByte(8);
            out.writeUTF("color");
            out.writeUTF(color instanceof NamedTextColor n ? n.toString() : hex(color.value()));
        }
        for (TextDecoration d : DECORATIONS) {
            TextDecoration.State state = s.decoration(d);
            if (state != TextDecoration.State.NOT_SET) {
                out.writeByte(1);
                out.writeUTF(d.toString());
                out.writeByte(state == TextDecoration.State.TRUE ? 1 : 0);
            }
        }
        List<Component> children = c.children();
        if (!children.isEmpty()) {
            out.writeByte(9);
            out.writeUTF("extra");
            out.writeByte(10);
            out.writeInt(children.size());
            for (Component child : children) {
                compound(child, out);
            }
        }
        out.writeByte(0);
    }

    /** « #RRGGBB », en majuscules comme PacketEvents. */
    private static String hex(int rgb) {
        char[] text = new char[7];
        text[0] = '#';
        for (int i = 1; i < 7; i++) {
            text[i] = HEX_UPPER[rgb >> (24 - 4 * i) & 15];
        }
        return new String(text);
    }

    /** Morceaux écrits dans un même composant : style de base du composant, style courant après les codes. */
    private static final class Segment {
        final int baseColor;
        final int baseDecorations;
        final StringBuilder text = new StringBuilder();
        int color;
        int decorations;

        Segment(int color, int decorations) {
            this.baseColor = color;
            this.baseDecorations = decorations;
            this.color = color;
            this.decorations = decorations;
        }
    }

    /** Style à écrire pour obtenir {@code color}/{@code decorations} sous un parent de style donné. */
    private static Style style(int color, int decorations, int parentColor, int parentDecorations) {
        Style.Builder b = Style.style();
        if (color != parentColor) {
            b.color(TextColor.color(color));
        }
        for (int i = 0; i < DECORATIONS.length; i++) {
            int bit = 1 << i;
            if ((decorations & bit) != (parentDecorations & bit)) {
                b.decoration(DECORATIONS[i], (decorations & bit) != 0);
            }
        }
        return b.build();
    }

    // ------------------------------------------------------------------------------------------------ tailles

    /** Composé NBT {text, styles} sans enfants, fin comprise. */
    private static int compoundSize(CharSequence text, Style s) {
        int n = 1 + 2 + 4 + 2 + mutf8(text);
        if (s.color() != null) {
            n += colorSize(s.color());
        }
        for (TextDecoration d : DECORATIONS) {
            if (s.decoration(d) != TextDecoration.State.NOT_SET) {
                n += 1 + 2 + d.toString().length() + 1;
            }
        }
        return n + 1;
    }

    /** Taille approchée d'un composant quelconque en NBT (repli). */
    public static int size(Component c) {
        if (c instanceof TextComponent t && !c.hasStyling() && c.children().isEmpty()) {
            return 1 + 2 + mutf8(t.content());
        }
        return 1 + tree(c);
    }

    private static int tree(Component c) {
        int n = c instanceof TextComponent t ? 1 + 2 + 4 + 2 + mutf8(t.content()) : 32;
        Style s = c.style();
        if (s.color() != null) {
            n += colorSize(s.color());
        }
        if (s.font() != null) {
            n += 1 + 2 + 4 + 2 + s.font().asString().length();
        }
        if (s.shadowColor() != null) {
            n += 1 + 2 + 12 + 4;
        }
        for (TextDecoration d : DECORATIONS) {
            if (s.decoration(d) != TextDecoration.State.NOT_SET) {
                n += 1 + 2 + d.toString().length() + 1;
            }
        }
        if (!c.children().isEmpty()) {
            n += 1 + 2 + 5 + 1 + 4;
            for (Component child : c.children()) {
                n += tree(child);
            }
        }
        return n + 1;
    }

    /** Entrée « color » : nom pour une couleur nommée, #RRGGBB sinon. */
    private static int colorSize(TextColor c) {
        return 1 + 2 + 5 + 2 + (c instanceof NamedTextColor n ? n.toString().length() : 7);
    }

    /** Longueur en UTF-8 modifié (chaînes NBT). */
    static int mutf8(CharSequence s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            n += ch >= 0x01 && ch <= 0x7F ? 1 : ch <= 0x7FF ? 2 : 3;
        }
        return n;
    }
}
