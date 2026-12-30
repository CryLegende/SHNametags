package org.Cry_Legende.sHNametags;

import com.github.retrooper.packetevents.protocol.nbt.NBT;
import com.github.retrooper.packetevents.protocol.nbt.NBTByte;
import com.github.retrooper.packetevents.protocol.nbt.NBTCompound;
import com.github.retrooper.packetevents.protocol.nbt.NBTInt;
import com.github.retrooper.packetevents.protocol.nbt.NBTList;
import com.github.retrooper.packetevents.protocol.nbt.NBTString;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.util.adventure.AdventureNBTSerializer;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.Cry_Legende.sHNametags.text.Format;
import org.Cry_Legende.sHNametags.text.Line;
import org.Cry_Legende.sHNametags.text.Wire;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La forme courte doit se dessiner exactement comme le texte d'origine. Le dessin est refait ici comme le client le fait
 * (styles hérités des parents, codes § appliqués dans chaque texte, un code couleur remet les styles à zéro) : chaque
 * caractère visible garde sa couleur et ses styles, chaque espace sa largeur et ses traits, chaque ligne sa place.
 */
class WireTest {

    private static final AdventureNBTSerializer NBT = new AdventureNBTSerializer(ClientVersion.V_26_3, false);
    private static final int[] LEGACY = {0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};
    private static final TextDecoration[] DECOS = {TextDecoration.OBFUSCATED, TextDecoration.BOLD,
            TextDecoration.STRIKETHROUGH, TextDecoration.UNDERLINED, TextDecoration.ITALIC};

    /** Un caractère tel que dessiné. */
    private record Glyph(int codepoint, int color, int decos) {
    }

    // ------------------------------------------------------------------------------------- dessin du client

    private static List<Glyph> draw(Component c) {
        List<Glyph> out = new ArrayList<>();
        visit(c, 0xFFFFFF, 0, out);
        return out;
    }

    private static void visit(Component c, int color, int decos, List<Glyph> out) {
        TextColor tc = c.style().color();
        int col = tc == null ? color : tc.value();
        int d = decos;
        for (int i = 0; i < DECOS.length; i++) {
            TextDecoration.State st = c.style().decoration(DECOS[i]);
            if (st == TextDecoration.State.TRUE) {
                d |= 1 << i;
            } else if (st == TextDecoration.State.FALSE) {
                d &= ~(1 << i);
            }
        }
        String text = ((TextComponent) c).content();
        int curColor = col;
        int curDecos = d;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '§') {
                if (i + 1 >= text.length()) {
                    break;
                }
                char code = Character.toLowerCase(text.charAt(++i));
                int hex = "0123456789abcdef".indexOf(code);
                int deco = "klmno".indexOf(code);
                if (hex >= 0) {
                    curColor = LEGACY[hex];
                    curDecos = 0;
                } else if (deco >= 0) {
                    curDecos |= 1 << deco;
                } else if (code == 'r') {
                    curColor = col;
                    curDecos = d;
                }
                continue;
            }
            out.add(new Glyph(ch, curColor, curDecos));
        }
        for (Component child : c.children()) {
            visit(child, col, d, out);
        }
    }

    /** Ce qui se voit : couleur et styles d'un caractère ; d'une espace, sa largeur et ses traits ; un retour, rien. */
    private static List<String> seen(Component c) {
        List<String> out = new ArrayList<>();
        for (Glyph g : draw(c)) {
            if (g.codepoint() == '\n') {
                out.add("NL");
            } else if (g.codepoint() == ' ') {
                boolean lines = (g.decos() & 0b1100) != 0;
                out.add("SP bold=" + ((g.decos() & 2) != 0) + " k=" + ((g.decos() & 1) != 0)
                        + (lines ? " lines=" + (g.decos() & 0b1100) + " color=" + g.color() : ""));
            } else {
                out.add((char) g.codepoint() + " " + Integer.toHexString(g.color()) + " " + g.decos());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------ taille NBT

    private static int nbtSize(Component c) {
        NBT n = NBT.serialize(c, PacketWrapper.createDummyWrapper(ClientVersion.V_26_3));
        return 1 + size(n);
    }

    private static int size(NBT t) {
        if (t instanceof NBTCompound c) {
            int n = 1;
            for (Map.Entry<String, NBT> e : c.getTags().entrySet()) {
                n += 1 + 2 + e.getKey().getBytes(StandardCharsets.UTF_8).length + size(e.getValue());
            }
            return n;
        }
        if (t instanceof NBTString s) {
            int n = 0;
            for (char ch : s.getValue().toCharArray()) {
                n += ch >= 1 && ch <= 0x7F ? 1 : ch <= 0x7FF ? 2 : 3;
            }
            return 2 + n;
        }
        if (t instanceof NBTList<?> l) {
            int n = 1 + 4;
            for (NBT x : l.getTags()) {
                n += size(x);
            }
            return n;
        }
        if (t instanceof NBTByte) {
            return 1;
        }
        if (t instanceof NBTInt) {
            return 4;
        }
        return 8;
    }

    /** Relit le NBT réseau écrit par Wire (tag racine sans nom). */
    private static NBT read(byte[] bytes) {
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes))) {
            NBT n = tag(in.readByte(), in);
            assertEquals(-1, in.read(), "rien après le tag racine");
            return n;
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    private static NBT tag(byte type, java.io.DataInputStream in) throws java.io.IOException {
        return switch (type) {
            case 1 -> new NBTByte(in.readByte());
            case 8 -> new NBTString(in.readUTF());
            case 9 -> {
                byte inner = in.readByte();
                int n = in.readInt();
                NBTList<NBTCompound> list = NBTList.createCompoundList();
                for (int i = 0; i < n; i++) {
                    list.addTag((NBTCompound) tag(inner, in));
                }
                yield list;
            }
            case 10 -> {
                NBTCompound c = new NBTCompound();
                byte t;
                while ((t = in.readByte()) != 0) {
                    String name = in.readUTF();
                    c.setTag(name, tag(t, in));
                }
                yield c;
            }
            default -> throw new AssertionError("type " + type);
        };
    }

    // ----------------------------------------------------------------------------------------------- essais

    private static void same(String... lines) {
        List<Component> cs = new ArrayList<>();
        for (String l : lines) {
            cs.add(l == null ? Component.empty() : Format.parse(l));
        }
        Component before = Component.join(JoinConfiguration.newlines(), cs);
        Wire.Text after = Wire.join(cs);
        assertEquals(seen(before), seen(after.component()), String.join(" | ", lines));
        assertEquals(nbtSize(after.component()), after.bytes(), "taille annoncée " + String.join(" | ", lines));
        if (after.nbt() != null) {
            assertEquals(after.bytes(), after.nbt().length, "taille des octets écrits");
            assertEquals(NBT.serialize(after.component(), PacketWrapper.createDummyWrapper(ClientVersion.V_26_3)), read(after.nbt()),
                    "octets écrits = NBT de PacketEvents : " + String.join(" | ", lines));
        }
        assertTrue(after.bytes() <= nbtSize(before), "jamais plus long : " + String.join(" | ", lines));
    }

    @Test
    void prodLinesDrawTheSame() {
        for (int phase = 0; phase < 21; phase++) {
            String name = Line.withPhase("<gradient:green:dark_green:{phase}>Banc03</gradient>", phase);
            same("%shtitres_titre_anime%", name, "&f20 &4❤ &7(&d#%superior_island_top_level_position%&7)");
            same("&a&lVIP&2&l+ &a" + name, "&f20 &4❤ &7(&d#12&7) &7♦");
            same("<b><gradient:#FF4B4B:#E50914>Netflix</gradient></b>", "&c&lSTAFF &r" + name, "&f7 &4❤");
            same("&8&l« &6&lEn combat &8&l»", name.replace("Banc03", "Cry_Legende"), "&f20 &4❤");
        }
    }

    @Test
    void blankRowsAndEmptyLinesKeepTheirPlace() {
        same("a", null, "b");
        same(null, "<gradient:red:gold>abc</gradient>", null, null);
        same(null, null);
        same("&lA &nB", " ", "&m C ");
        same("<u>x</u> y", "  <st> </st>  ");
    }

    @Test
    void legacyCodesAndHexMix() {
        same("&#33DD33Vert &lgras &#123456hex &rfin");
        same("<bold><#FF0000>a<#00FF00>b</bold>c");
        same("&7&lGris &f&oBlanc &#ABCDEF&nSouligné &kX");
        same("<gradient:#FF8A4C:#FF3B5C><b>Skill</b>Aura</gradient>");
        same("<italic>&cRouge <b>et gras</b></italic>");
    }

    @Test
    void hexColorsAreWrittenByteForByteLikeStringFormat() throws java.io.IOException {
        Random r = new Random(11);
        List<Integer> colors = new ArrayList<>(List.of(0x000001, 0x00000F, 0x0000AB, 0x0A0B0C, 0x123456, 0xABCDEF, 0xF00000, 0xFFFFFE));
        while (colors.size() < 200) {
            int color = r.nextInt(0x1000000);
            boolean legacy = false;
            for (int l : LEGACY) {
                legacy |= l == color;
            }
            if (!legacy) {
                colors.add(color);
            }
        }
        for (int color : colors) {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream out = new java.io.DataOutputStream(bytes);
            out.writeByte(10);
            out.writeByte(8);
            out.writeUTF("text");
            out.writeUTF("Cry");
            out.writeByte(8);
            out.writeUTF("color");
            out.writeUTF(String.format("#%06X", color));
            out.writeByte(0);
            assertArrayEquals(bytes.toByteArray(), Wire.join(List.of(Component.text("Cry", TextColor.color(color)))).nbt(),
                    Integer.toHexString(color));
        }
    }

    @Test
    void complexComponentsFallBack() {
        List<Component> cs = List.of(Component.translatable("block.minecraft.stone"), Format.parse("&aok"));
        Wire.Text t = Wire.join(cs);
        assertTrue(t.bytes() > 0);
    }

    @Test
    void randomTextsDrawTheSame() {
        Random r = new Random(7);
        String[] pieces = {"&a", "&l", "&r", "&#12AB34", "&#FFAA00", "&n", "&m", "&o", "&k", " ", "  ", "abc", "❤", "é",
                "<gradient:red:blue>xyz</gradient>", "<b>", "</b>", "<#00FFAA>", "<gray>", "<u>", "<st>", "<reset>"};
        for (int k = 0; k < 3000; k++) {
            int n = 1 + r.nextInt(3);
            String[] lines = new String[n];
            for (int i = 0; i < n; i++) {
                StringBuilder b = new StringBuilder();
                int m = r.nextInt(8);
                for (int j = 0; j < m; j++) {
                    b.append(pieces[r.nextInt(pieces.length)]);
                }
                lines[i] = r.nextInt(10) == 0 ? null : b.toString();
            }
            same(lines);
        }
    }

    /** La taille à l'écran compte toutes les lignes et la plus longue, jamais trop petite. */
    @org.junit.jupiter.api.Test
    void tailleDUnTexte() {
        Wire.Text t = Wire.join(java.util.List.of(net.kyori.adventure.text.Component.text("ab"), net.kyori.adventure.text.Component.empty(),
                net.kyori.adventure.text.Component.text("20 ").append(net.kyori.adventure.text.Component.text("❤"))));
        org.junit.jupiter.api.Assertions.assertEquals(3, t.lines());
        org.junit.jupiter.api.Assertions.assertEquals(31, t.width());
    }
}
