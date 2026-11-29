import android.view.inputmethod.EditorInfo;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Exercise the compiled bridge against the private build input using an in-memory editor. */
public final class VocabularyTest {
    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    static oqg nativeWord(String label, boolean literal) {
        oqd b = new oqd();
        b.a = label;
        oqg item = b.a();
        if (literal) item.e = oqf.b;
        return item;
    }

    static List<oqg> batch(String raw) {
        return Arrays.asList(nativeWord(raw, true), nativeWord("ordinary", false));
    }

    static EditorInfo field(int type) {
        EditorInfo info = new EditorInfo();
        info.inputType = type;
        return info;
    }

    static final class Editor implements oqw {
        String before = "", after = "";
        boolean selected;
        int offset, reads;

        public oxh gc(int left, int right, int flags) {
            reads++;
            int start = Math.max(0, before.length() - left);
            return new oxh(before.substring(start), after.substring(0, Math.min(right, after.length())),
                    offset < 0 ? -1 : offset + start, selected);
        }

        void apply(pvx replacement) {
            check(replacement.right == 0 && replacement.forward && replacement.autoSpace, "Native replace route");
            before = before.substring(0, before.length() - replacement.left) + replacement.text;
        }
    }

    static oqg get(List<oqg> items, String text) {
        for (oqg item : items) if (text.contentEquals(item.a)) return item;
        throw new AssertionError("Missing suggestion for " + text);
    }

    public static void main(String[] args) {
        EditorInfo info = field(1);
        Editor e = new Editor();
        String preceding = "A few words. ";
        int prefixes = 0;
        for (String term : ApprovedTerms.WORDS) {
            String lower = term.toLowerCase(Locale.ROOT);
            for (int len = 3; len <= term.length(); len++) {
                String prefix = lower.substring(0, len);
                if (prefix.endsWith(" ")) continue;
                e.before = preceding + prefix;
                String token = prefix.substring(prefix.lastIndexOf(' ') + 1);
                List<oqg> nativeBatch = batch(token);
                oqg highlighted = nativeBatch.get(1);
                List<oqg> shown = AsiVocabulary.offer(nativeBatch, highlighted, info, e);
                check(shown.contains(highlighted) && shown.get(0) == nativeBatch.get(0), "Preserve existing picks");
                check(nativeBatch.size() == 2 && !AsiVocabulary.isChoice(highlighted), "Native list mutated");
                check(e.before.equals(preceding + prefix), "Display changed editor contents");
                oqg offered = get(shown, term);
                if (AsiVocabulary.isChoice(offered)) {
                    pvx change = AsiVocabulary.replacement(offered, info, e);
                    check(change != null, "Live pick rejected");
                    e.apply(change);
                    check(e.before.equals(preceding + term), "Bad replacement casing or bounds");
                } else {
                    check(term.equals(prefix), "Unexpected native pick");
                }
                prefixes++;
            }
            String shortKey = lower.substring(0, 2);
            e.before = preceding + shortKey;
            List<oqg> shortBatch = batch(shortKey);
            check(AsiVocabulary.offer(shortBatch, null, info, e) == shortBatch, "Offered after two letters");
        }

        // Confirm every three-letter collision appears in the visible slots in approval order.
        for (String term : ApprovedTerms.WORDS) {
            String key = term.substring(0, 3).toLowerCase(Locale.ROOT);
            e.before = key;
            List<oqg> shown = AsiVocabulary.offer(batch(key), null, info, e);
            int position = 1;
            for (String other : ApprovedTerms.WORDS) {
                if (other.regionMatches(true, 0, key, 0, 3) && !other.equals(key))
                    check(other.contentEquals(shown.get(position++).a), "Wrong collision order");
            }
        }

        String term = ApprovedTerms.WORDS[0];
        String key = term.substring(0, 3).toLowerCase(Locale.ROOT);
        List<oqg> words = batch(key);
        e.before = preceding + key;
        oqg pick = get(AsiVocabulary.offer(words, null, info, e), term);
        check(AsiVocabulary.replacement(pick, field(1), e) == null, "Cross-editor stale pick");
        e.offset = 12;
        check(AsiVocabulary.replacement(pick, info, e) == null, "Moved cursor");
        e.offset = 0;
        e.before += "x";
        check(AsiVocabulary.replacement(pick, info, e) == null, "Typed ahead");
        e.before = preceding + key;
        e.selected = true;
        check(AsiVocabulary.offer(words, null, info, e) == words && AsiVocabulary.replacement(pick, info, e) == null, "Selection");
        e.selected = false;
        e.after = "x";
        check(AsiVocabulary.replacement(pick, info, e) == null, "Inside a word");
        e.after = "";
        e.before = preceding + "xx" + key;
        check(AsiVocabulary.offer(words, null, info, e) == words, "Inside longer token");
        e.before = preceding + key;
        List<oqg> noRaw = Arrays.asList(nativeWord("original", false), nativeWord("native", false));
        check(AsiVocabulary.isChoice(get(AsiVocabulary.offer(noRaw, null, info, e), term)), "No raw fallback");
        int reads = e.reads;
        for (int type : new int[]{0, 2, 3, 129, 145, 225, 0x80001}) {
            check(AsiVocabulary.offer(words, null, field(type), e) == words, "Ineligible field");
        }
        info.imeOptions = 0x1000000;
        check(AsiVocabulary.offer(words, null, info, e) == words, "Private editor");
        info.imeOptions = 0;
        List<oqg> unrelated = batch("zzz");
        check(AsiVocabulary.offer(unrelated, null, info, e) == unrelated && reads == e.reads, "Unneeded editor read");
        check(AsiVocabulary.first(AsiVocabulary.page(words, 0)) && !AsiVocabulary.first(AsiVocabulary.page(words, 3)), "Paging");
        System.out.println(ApprovedTerms.WORDS.length + " terms, " + prefixes + " matching prefixes, collision and editor checks passed");
    }
}

// Test doubles for the binary host interface. These are excluded from release classes.
final class oqf { public static oqf b = new oqf(); }
final class oqg { public CharSequence a; public Object m; public oqf e; }
final class oqd {
    public CharSequence a;
    public Object m;
    public oqg a() { oqg item = new oqg(); item.a = a; item.m = m; return item; }
}
interface oqw { oxh gc(int left, int right, int flags); }
final class oxh {
    final String before, after;
    public final int e;
    final boolean selected;
    oxh(String before, String after, int offset, boolean selected) {
        this.before = before; this.after = after; this.e = offset; this.selected = selected;
    }
    public int b() { return e + before.length(); }
    public boolean o() { return selected; }
    public CharSequence n() { return before; }
    public CharSequence m() { return after; }
}
final class pvx {
    final int left, right;
    final CharSequence text;
    final boolean forward, autoSpace;
    public pvx(int left, int right, CharSequence text, boolean forward, int reason, boolean autoSpace, boolean convert) {
        this.left = left; this.right = right; this.text = text; this.forward = forward; this.autoSpace = autoSpace;
    }
}
