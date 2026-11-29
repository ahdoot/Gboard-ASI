package local.gboard.asi;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Compares the first interrupted hypothesis with speech that actually reached the editor. */
final class DeliveredWords {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    private final String shown;
    private final List<String> words;

    DeliveredWords(String shown) {
        this.shown = shown.trim();
        words = new ArrayList<>();
        Matcher m = WORD.matcher(this.shown);
        while (m.find()) words.add(m.group());
    }

    static boolean shortPartial(String text) {
        Matcher matcher = WORD.matcher(text);
        return !matcher.find() || !matcher.find() || !matcher.find();
    }

    String remaining(String incoming, boolean alreadyFinal) {
        if (shown.isEmpty() || incoming.isEmpty()) return incoming;
        if (shown.equals(incoming) && !alreadyFinal) return "";
        if (!alreadyFinal && incoming.startsWith(shown) && incoming.length() > shown.length()
                && Character.isIdeographic(incoming.codePointAt(shown.length()))) {
            return incoming.substring(shown.length());
        }
        Matcher m = WORD.matcher(incoming);
        List<String> hypothesis = new ArrayList<>();
        List<Integer> starts = new ArrayList<>();
        while (m.find()) {
            starts.add(m.start());
            hypothesis.add(m.group());
        }
        if (hypothesis.isEmpty()) return !alreadyFinal && shown.endsWith(incoming) ? "" : incoming;
        if (words.isEmpty()) return incoming;

        // Prefer the full prefix. A provider can also repeat just the tail of the live phrase.
        int prefix = matching(0, hypothesis);
        int overlap = 0;
        for (int n = Math.min(words.size(), hypothesis.size()); n > 0; n--) {
            if (matching(words.size() - n, hypothesis) == n) {
                overlap = n;
                break;
            }
        }
        // Across an already-closed utterance a short repetition ("yes", "thank you") is
        // ambiguous. Require a cleared composer and a substantial matching tail in that case.
        int count;
        if (alreadyFinal) {
            count = overlap >= 3 ? overlap : 0;
        } else if (prefix == words.size() || prefix == hypothesis.size()) {
            count = prefix;
        } else {
            count = overlap >= 2 || overlap == hypothesis.size() ? overlap : 0;
        }
        if (count == 0) return incoming;
        if (count == hypothesis.size()) return "";
        return incoming.substring(starts.get(count));
    }

    private int matching(int start, List<String> incoming) {
        int i = 0;
        while (start + i < words.size() && i < incoming.size()
                && words.get(start + i).equalsIgnoreCase(incoming.get(i))) i++;
        return i;
    }
}
