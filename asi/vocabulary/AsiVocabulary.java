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
        final boolean pinned, email;

        Choice(EditorInfo owner, String prefix, String term, int cursor, boolean pinned, boolean email) {
            this.owner = owner;
            this.prefix = prefix;
            this.term = term;
            this.cursor = cursor;
            this.pinned = pinned;
            this.email = email;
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

    public static boolean emailField(EditorInfo info) {
        if (info == null) return false;
        int variation = info.inputType & InputType.TYPE_MASK_VARIATION;
        return variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS;
    }

    private static String pinnedPrefix(String text) {
        int end = text.length(), start = end;
        while (start > 0 && wordPart(text.charAt(start - 1))) start--;
        int length = end - start;
        if (length < 3) return null;
        for (String term : PinnedTerms.WORDS)
            if (term.regionMatches(true, 0, text, start, length)) return text.substring(start);
        return null;
    }

    private static boolean emailContext(EditorInfo info, String before, String typed, CharSequence after) {
        if (emailField(info) || (after.length() > 0 && after.charAt(0) == '@')) return true;
        int i = before.length() - typed.length();
        // A domain may have subdomains. Stop at the boundary of the current address.
        while (i > 0) {
            char c = before.charAt(i - 1);
            if (c == '@') return i >= 2 && !Character.isWhitespace(before.charAt(i - 2));
            if (!Character.isLetterOrDigit(c) && c != '.' && c != '-') break;
            i--;
        }
        return false;
    }

    private static oqg choice(EditorInfo info, String typed, String term, int cursor,
                              boolean pinned, boolean email, int position) {
        oqd builder = new oqd();
        builder.a = term;
        builder.l = position;
        builder.m = new Choice(info, typed, term, cursor, pinned, email);
        return builder.a();
    }

    private static boolean pinnedLabel(oqg candidate) {
        if (candidate == null || candidate.a == null) return false;
        String label = candidate.a.toString();
        for (String term : PinnedTerms.WORDS) if (term.equalsIgnoreCase(label)) return true;
        return false;
    }

    private static List<oqg> pins(List<oqg> batch, EditorInfo info, oxh window, String typed, boolean email) {
        ArrayList<oqg> result = new ArrayList<>(batch.size() + PinnedTerms.WORDS.length);
        // The native strip stably sorts on this field before laying out the visible slots.
        int firstPosition = 0;
        for (oqg item : batch) if (item != null) firstPosition = Math.min(firstPosition, item.l);
        int cursor = window.e < 0 ? -1 : window.b();
        int count = email ? 1 : PinnedTerms.WORDS.length;
        for (int i = 0; i < count; i++) {
            String term = PinnedTerms.WORDS[i];
            if (term.regionMatches(true, 0, typed, 0, typed.length()))
                result.add(choice(info, typed, term, cursor, true, email, firstPosition));
        }
        for (oqg item : batch) {
            // Keep ordinary native suggestions (including the raw token when it is distinct).
            if (!pinnedLabel(item)) result.add(item);
        }
        return result;
    }

    public static List<oqg> offer(List<oqg> nativeBatch, oqg highlighted, EditorInfo info, oqw editor) {
        if (!eligible(info)) return nativeBatch;
        oqg literal = null;
        for (oqg candidate : nativeBatch) {
            if (candidate != null && candidate.e == oqf.b && candidate.a != null) {
                literal = candidate;
                String raw = candidate.a.toString();
                if (pinnedPrefix(raw) == null && !possibleFragment(raw)) return nativeBatch;
                break;
            }
        }
        oxh window = surrounding(editor);
        if (window == null) return nativeBatch;
        String before = window.n().toString();
        // Batches can arrive after another keypress. Use the next batch when a
        // literal no longer describes the text at the cursor.
        if (literal != null && !before.endsWith(literal.a.toString())) return nativeBatch;

        String pinned = pinnedPrefix(before);
        if (pinned != null) return pins(nativeBatch, info, window, pinned, emailContext(info, before, pinned, window.m()));
        if (nativeBatch.isEmpty()) return nativeBatch;
        String typed = prefix(before);
        if (typed == null) return nativeBatch;

        ArrayList<oqg> result = new ArrayList<>(nativeBatch.size() + 2);
        oqg leading = literal != null ? literal : nativeBatch.get(0);
        if (leading != null) result.add(leading);
        for (String term : ApprovedTerms.WORDS) {
            if (!term.regionMatches(true, 0, typed, 0, typed.length()) || label(leading, term)) continue;
            if (label(highlighted, term)) {
                result.add(highlighted);
            } else {
                result.add(choice(info, typed, term, window.e < 0 ? -1 : window.b(), false, false, 0));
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

    /** Some address editors have no decoder candidates to drive the normal strip refresh. */
    public static boolean showPins(EditorInfo info, oqw editor, boolean previouslyShown) {
        List<oqg> picks = offer(java.util.Collections.emptyList(), null, info, editor);
        boolean visible = !picks.isEmpty();
        if (visible || previouslyShown) editor.a(picks, null, false);
        return visible;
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
        String before = window.n().toString();
        if (!choice.prefix.equals(choice.pinned ? pinnedPrefix(before) : prefix(before))) return null;
        if (choice.pinned && choice.email != emailContext(info, before, choice.prefix, window.m())) return null;
        // Address picks use the host's exact range replacement, with no decoder auto-spacing.
        return new pvx(choice.prefix.length(), 0, choice.term, !choice.email, 1, !choice.email, false);
    }
}
