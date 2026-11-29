import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import java.util.ArrayList;
import java.util.List;

/** Local, tap-only completions for the normal Latin typing strip. */
public final class AsiVocabulary {
    private static final int MAX_TERM_LENGTH = 64;

    private static final class Choice {
        final EditorInfo owner;
        final String prefix;
        final String term;
        final int cursor;

        Choice(EditorInfo owner, String prefix, String term, int cursor) {
            this.owner = owner;
            this.prefix = prefix;
            this.term = term;
            this.cursor = cursor;
        }
    }

    // Gboard fetches strip candidates in pages. Tag the first slice inside its
    // existing lock so that expanding or scrolling does not repeat completions.
    private static final class FirstPage extends ArrayList<oqg> {
        private static final long serialVersionUID = 1L;
        FirstPage(List<oqg> slice) { super(slice); }
    }

    public static ArrayList<oqg> page(List<oqg> slice, int offset) {
        return offset == 0 ? new FirstPage(slice) : new ArrayList<>(slice);
    }

    public static boolean first(List<oqg> page) { return page instanceof FirstPage; }

    static boolean eligible(EditorInfo info) {
        if (info == null || (info.inputType & InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT
                || (info.inputType & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0
                || (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return false;
        switch (info.inputType & InputType.TYPE_MASK_VARIATION) {
            case InputType.TYPE_TEXT_VARIATION_PASSWORD:
            case InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD:
            case InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD:
                return false;
            default:
                return true;
        }
    }

    private static boolean wordPart(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '_' || Character.getType(ch) == Character.NON_SPACING_MARK;
    }

    // Raw candidates, when present, cheaply rule out most keystrokes before an editor read.
    // Check inner words as well so a partly typed phrase can still be completed.
    private static boolean possibleFragment(String raw) {
        if (raw.isEmpty()) return false;
        for (String term : ApprovedTerms.WORDS) {
            if (raw.length() >= 3 && term.regionMatches(true, 0, raw, 0, raw.length())) return true;
            for (int i = term.indexOf(' '); i >= 0; i = term.indexOf(' ', i + 1)) {
                if (term.regionMatches(true, i + 1, raw, 0, raw.length())) return true;
            }
        }
        return false;
    }

    private static oxh surrounding(oqw editor) {
        if (editor == null) return null;
        oxh window = editor.gc(MAX_TERM_LENGTH + 1, 1, 0);
        if (window == null || window.o()) return null;
        CharSequence after = window.m();
        return after.length() > 0 && wordPart(after.charAt(0)) ? null : window;
    }

    // Match only a whole token or phrase ending at the caret. The extra character
    // in the window distinguishes a word boundary from a clipped longer word.
    static String prefix(String before) {
        int end = before.length();
        if (end < 3 || !wordPart(before.charAt(end - 1))) return null;
        for (int start = Math.max(0, end - MAX_TERM_LENGTH); start <= end - 3; start++) {
            if ((start != 0 && wordPart(before.charAt(start - 1))) || !Character.isLetter(before.charAt(start))) continue;
            int length = end - start;
            for (String term : ApprovedTerms.WORDS) {
                if (term.regionMatches(true, 0, before, start, length)) return before.substring(start);
            }
        }
        return null;
    }

    private static boolean label(oqg candidate, String term) {
        return candidate != null && candidate.a != null && term.contentEquals(candidate.a);
    }

    public static List<oqg> offer(List<oqg> nativeBatch, oqg highlighted, EditorInfo info, oqw editor) {
        if (nativeBatch.isEmpty() || !eligible(info)) return nativeBatch;
        oqg literal = null;
        for (oqg candidate : nativeBatch) {
            if (candidate != null && candidate.e == oqf.b && candidate.a != null) {
                literal = candidate;
                if (!possibleFragment(candidate.a.toString())) return nativeBatch;
                break;
            }
        }
        oxh window = surrounding(editor);
        if (window == null) return nativeBatch;
        String before = window.n().toString();
        String typed = prefix(before);
        if (typed == null) return nativeBatch;
        // Batches can arrive after another keypress. Use the next batch when a
        // literal no longer describes the text at the cursor.
        if (literal != null && !before.endsWith(literal.a.toString())) return nativeBatch;

        ArrayList<oqg> result = new ArrayList<>(nativeBatch.size() + 2);
        oqg leading = literal != null ? literal : nativeBatch.get(0);
        if (leading != null) result.add(leading);
        for (String term : ApprovedTerms.WORDS) {
            if (!term.regionMatches(true, 0, typed, 0, typed.length()) || label(leading, term)) continue;
            if (label(highlighted, term)) {
                result.add(highlighted);
            } else {
                oqd builder = new oqd();
                builder.a = term;
                builder.m = new Choice(info, typed, term, window.e < 0 ? -1 : window.b());
                result.add(builder.a());
            }
        }
        if (result.size() <= 1 && leading != null) return nativeBatch;
        int prioritizedCount = result.size();
        for (oqg candidate : nativeBatch) {
            if (candidate == leading) continue;
            boolean duplicate = false;
            for (int i = 0; i < prioritizedCount; i++) {
                oqg other = result.get(i);
                if (other == candidate || (isChoice(other) && label(candidate, other.a.toString()))) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) result.add(candidate);
        }
        return result;
    }

    public static boolean isChoice(oqg candidate) {
        return candidate != null && candidate.m instanceof Choice;
    }

    /** Called only on an explicit candidate pick, before the ordinary decoder selection. */
    public static pvx replacement(oqg candidate, EditorInfo info, oqw editor) {
        Choice choice = (Choice) candidate.m;
        if (info != choice.owner || !eligible(info)) return null;
        oxh window = surrounding(editor);
        if (window == null || (choice.cursor >= 0 && (window.e < 0 || window.b() != choice.cursor))) return null;
        if (!choice.prefix.equals(prefix(window.n().toString()))) return null;
        return new pvx(choice.prefix.length(), 0, choice.term, true, 1, true, false);
    }
}
