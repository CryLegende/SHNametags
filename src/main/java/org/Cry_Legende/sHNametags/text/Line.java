package org.Cry_Legende.sHNametags.text;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Ligne de config découpée en morceaux : texte fixe et placeholders {@code %…%} (lus un par un, chacun à son rythme).
 * Une ligne animée ({@code {phase}} ou placeholder qui a un équivalent immobile) porte aussi sa version immobile,
 * envoyée aux joueurs qui la voient de loin.
 */
public final class Line {

    /** Placeholder de la ligne : texte exact, clé en minuscules (cadence, remplacements). */
    public record Token(String text, String key) {
    }

    public static final String PHASE = "{phase}";
    public static final String NEGATIVE_PHASE = "{-phase}";

    private final List<Object> parts;
    private final boolean phase;
    private final Line still;

    private Line(String raw, Line still) {
        this.parts = split(raw);
        this.phase = raw.contains(PHASE) || raw.contains(NEGATIVE_PHASE);
        this.still = still;
    }

    /** @param stillPlaceholders placeholder animé ({@code %a%}) → équivalent immobile ({@code %b%}) */
    public static Line compile(String raw, Map<String, String> stillPlaceholders) {
        String still = raw;
        for (Map.Entry<String, String> e : stillPlaceholders.entrySet()) {
            String from = e.getKey();
            String to = e.getValue();
            still = still.replace(from, to);
            if (from.length() > 2 && to.length() > 2 && to.startsWith("%") && to.endsWith("%")) {
                // Aussi entre accolades dans un autre placeholder : %changeoutput_…_else:{shtitres_titre_anime}%
                still = still.replace("{" + from.substring(1, from.length() - 1) + "}", "{" + to.substring(1, to.length() - 1) + "}");
            }
        }
        still = still.replace(NEGATIVE_PHASE, "0").replace(PHASE, "0");
        return new Line(raw, still.equals(raw) ? null : new Line(still, null));
    }

    /** Morceaux : {@link String} (texte fixe) ou {@link Token}. */
    public List<Object> parts() {
        return parts;
    }

    public boolean hasPhase() {
        return phase;
    }

    /** Version immobile, ou null si la ligne ne bouge pas d'elle-même. */
    public Line still() {
        return still;
    }

    static List<Object> split(String raw) {
        List<Object> out = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        int i = 0;
        while (i < raw.length()) {
            char c = raw.charAt(i);
            if (c == '%') {
                int end = raw.indexOf('%', i + 1);
                if (end > i + 1 && Character.isLetterOrDigit(raw.charAt(i + 1)) && raw.indexOf('_', i + 1) > i && raw.indexOf('_', i + 1) < end) {
                    if (!text.isEmpty()) {
                        out.add(text.toString());
                        text.setLength(0);
                    }
                    String token = raw.substring(i, end + 1);
                    out.add(new Token(token, token.toLowerCase(Locale.ROOT)));
                    i = end + 1;
                    continue;
                }
            }
            text.append(c);
            i++;
        }
        if (!text.isEmpty()) {
            out.add(text.toString());
        }
        return List.copyOf(out);
    }

    /**
     * Phase d'un dégradé qui tourne : de -1 à 1 par pas de 0,1, un pas par tick (21 pas, un peu plus d'une seconde).
     */
    public static String phase(long tick, boolean negative) {
        int tenths = (int) Math.floorMod(tick, 21L) - 10;
        if (negative) {
            tenths = -tenths;
        }
        if (tenths == 0) {
            return "0";
        }
        if (tenths == 10 || tenths == -10) {
            return tenths > 0 ? "1" : "-1";
        }
        return (tenths < 0 ? "-0." : "0.") + Math.abs(tenths);
    }

    /** Remplace {@code {phase}} et {@code {-phase}} dans un texte déjà assemblé. */
    public static String withPhase(String text, long tick) {
        if (text.indexOf('{') < 0) {
            return text;
        }
        return text.replace(NEGATIVE_PHASE, phase(tick, true)).replace(PHASE, phase(tick, false));
    }
}
