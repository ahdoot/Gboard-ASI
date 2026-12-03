package local.gboard.asi;

import java.util.List;

public final class VoiceSpellingsTest {
    private static void check(String raw, String expected) {
        String actual = VoiceSpellings.format(raw);
        if (!expected.equals(actual) || !actual.equals(VoiceSpellings.format(actual)))
            throw new AssertionError(raw + " -> " + actual + ", expected " + expected);
    }

    public static void main(String[] args) {
        check("load two palates", "load two pallets");
        check("load two palettes", "load two pallets");
        check("Palates are ready. Palettes too!", "Pallets are ready. Pallets too!");
        check("two PALATES, three palates", "two pallets, three pallets");
        check("palate, Pilates, pallets, palatescale", "palate, Pilates, pallets, palatescale");
        check("a@palates.com or https://example.org/palates and two palates.",
              "a@palates.com or https://example.org/palates and two pallets.");
        check("two_palates", "two_palates");
        check("", "");
        if (VoiceSpellings.format(null) != null) throw new AssertionError("null result");
        List<String> hints = VoiceSpellings.hints();
        if (!hints.contains("pallets")) throw new AssertionError("warehouse hint");
        for (String[] row : VoiceTerms.REPLACE) {
            if (!hints.contains(row[0])) throw new AssertionError("missing client hint");
            for (String alias : row) {
                String spoken = alias.toLowerCase(java.util.Locale.ROOT);
                check("for " + spoken + ", please", "for " + row[0] + ", please");
                check("for " + spoken.replace(' ', '‑'), "for " + row[0]);
                check("for " + spoken + "’s order", "for " + row[0] + "’s order");
            }
        }
        for (String name : VoiceTerms.HINT) {
            if (!hints.contains(name)) throw new AssertionError("missing hint");
            String word = name.toLowerCase(java.util.Locale.ROOT);
            check("some " + word + " please", "some " + word + " please");
        }
        hints.clear();
        if (VoiceSpellings.hints().isEmpty()) throw new AssertionError("shared mutable hints");
        System.out.println("Voice spelling, word boundaries, untouched addresses and phrase hints passed.");
    }
}
