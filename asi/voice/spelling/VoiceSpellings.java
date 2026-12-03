package local.gboard.asi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Applies whole spoken forms to one fresh hypothesis before live display or buffering. */
public final class VoiceSpellings {
    private static final String WORD = "[\\p{L}\\p{M}\\p{N}_]";
    private static final Pattern SEPARATOR = Pattern.compile("[\\p{Zs}\\t\\-‐‑]+");
    private static final Pattern DOMAIN = Pattern.compile("[\\p{L}\\p{N}-]\\.[\\p{L}]{2,}");
    private static final Map<String, String> replacements = new HashMap<>();
    private static final Pattern forms;

    static {
        replacements.put("palates", "pallets");
        replacements.put("palettes", "pallets");
        for (String[] row : VoiceTerms.REPLACE) {
            for (String alias : row) replacements.put(key(alias), row[0]);
        }
        ArrayList<String> names = new ArrayList<>(replacements.keySet());
        names.sort((a, b) -> Integer.compare(b.length(), a.length()));
        StringBuilder pattern = new StringBuilder("(?<!").append(WORD).append(")(?:");
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) pattern.append('|');
            String[] tokens = names.get(i).split(" ");
            for (int j = 0; j < tokens.length; j++) {
                if (j > 0) pattern.append(SEPARATOR.pattern());
                pattern.append(Pattern.quote(tokens[j]));
            }
        }
        forms = Pattern.compile(pattern.append(")(?!").append(WORD).append(')').toString(),
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private VoiceSpellings() {}

    private static String key(String value) {
        return SEPARATOR.matcher(value.toLowerCase(Locale.ROOT)).replaceAll(" ");
    }

    private static boolean address(String phrase, int start, int end) {
        while (start > 0 && !Character.isWhitespace(phrase.charAt(start - 1))) start--;
        while (end < phrase.length() && !Character.isWhitespace(phrase.charAt(end))) end++;
        String token = phrase.substring(start, end);
        return token.indexOf('@') >= 0 || token.contains("://") || DOMAIN.matcher(token).find();
    }

    private static boolean sentenceStart(String text, int start) {
        for (int i = start - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == '\n' || ".!?…".indexOf(c) >= 0) return true;
            if (!Character.isWhitespace(c) && "\"'“‘(".indexOf(c) < 0) return false;
        }
        return true;
    }

    public static String format(String text) {
        if (text == null || text.isEmpty()) return text;
        Matcher matches = forms.matcher(text);
        StringBuilder out = null;
        int copied = 0;
        while (matches.find()) {
            String surface = matches.group();
            String replacement = replacements.get(key(surface));
            if (replacement == null || surface.equals(replacement) || address(text, matches.start(), matches.end())) continue;
            if (replacement.equals("pallets") && Character.isUpperCase(surface.charAt(0))
                    && sentenceStart(text, matches.start())) replacement = "Pallets";
            if (out == null) out = new StringBuilder(text.length());
            out.append(text, copied, matches.start()).append(replacement);
            copied = matches.end();
        }
        return out == null ? text : out.append(text, copied, text.length()).toString();
    }

    static ArrayList<String> hints() {
        // Android receives a fresh list for each recognition request.
        ArrayList<String> names = new ArrayList<>();
        names.add("pallets");
        for (String[] row : VoiceTerms.REPLACE) names.add(row[0]);
        names.addAll(Arrays.asList(VoiceTerms.HINT));
        return names;
    }
}
