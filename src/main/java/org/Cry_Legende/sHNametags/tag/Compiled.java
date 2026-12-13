package org.Cry_Legende.sHNametags.tag;

import org.Cry_Legende.sHNametags.config.Settings;
import org.Cry_Legende.sHNametags.text.Line;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Groupes de la config avec leurs lignes découpées une fois pour toutes (à chaque chargement). */
record Compiled(Settings settings, List<Group> groups, int render) {

    record Block(List<Line> lines, Settings.Condition condition, Line.Token conditionToken) {
    }

    record Group(String name, String permission, List<Block> blocks, boolean animated) {
    }

    static Compiled of(Settings s, int render) {
        List<Group> groups = new ArrayList<>();
        for (Settings.Group g : s.groups) {
            List<Block> blocks = new ArrayList<>();
            boolean animated = false;
            for (Settings.Block b : g.blocks()) {
                List<Line> lines = new ArrayList<>();
                for (String raw : b.lines()) {
                    Line line = Line.compile(raw, s.still);
                    animated |= line.still() != null;
                    lines.add(line);
                }
                Line.Token token = null;
                if (b.condition() != null) {
                    String p = b.condition().placeholder();
                    token = new Line.Token(p, p.toLowerCase(Locale.ROOT));
                }
                blocks.add(new Block(List.copyOf(lines), b.condition(), token));
            }
            groups.add(new Group(g.name(), g.permission(), List.copyOf(blocks), animated));
        }
        return new Compiled(s, List.copyOf(groups), render);
    }
}
