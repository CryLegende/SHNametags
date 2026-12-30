package org.Cry_Legende.sHNametags.tag;

import org.Cry_Legende.sHNametags.config.Settings;
import org.Cry_Legende.sHNametags.text.Line;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Groupes de la config avec leurs lignes découpées une fois pour toutes (à chaque chargement). */
record Compiled(Settings settings, List<Group> groups, int render) {

    /**
     * @param simple       lignes du pseudo simple ({@code simple.hidden-lines} retirées)
     * @param simpleCombat les mêmes quand le porteur est dans une zone de combat ({@code simple.combat-lines} rendues)
     */
    record Block(List<Line> lines, List<Line> simple, List<Line> simpleCombat, Settings.Condition condition, Line.Token conditionToken) {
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
                List<Line> simple = new ArrayList<>();
                List<Line> simpleCombat = new ArrayList<>();
                for (String raw : b.lines()) {
                    Line line = Line.compile(raw, s.still);
                    animated |= line.still() != null;
                    lines.add(line);
                    boolean kept = s.simpleHidden.stream().noneMatch(raw::contains);
                    if (kept) {
                        simple.add(line);
                    }
                    if (kept || s.simpleCombat.stream().anyMatch(raw::contains)) {
                        simpleCombat.add(line);
                    }
                }
                Line.Token token = null;
                if (b.condition() != null) {
                    String p = b.condition().placeholder();
                    token = new Line.Token(p, p.toLowerCase(Locale.ROOT));
                }
                blocks.add(new Block(List.copyOf(lines), List.copyOf(simple), List.copyOf(simpleCombat), b.condition(), token));
            }
            groups.add(new Group(g.name(), g.permission(), List.copyOf(blocks), animated));
        }
        return new Compiled(s, List.copyOf(groups), render);
    }
}
