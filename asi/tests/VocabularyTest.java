import android.view.inputmethod.EditorInfo;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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

        List<oqg> displayed;
        public void a(List<oqg> picks, oqg highlighted, boolean more) { displayed = picks; }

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
        List<String> pins = Arrays.asList(PinnedTerms.WORDS);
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
                boolean pinned = pins.stream().anyMatch(t -> t.toLowerCase(Locale.ROOT).startsWith(prefix));
                check(shown.contains(highlighted) && (pinned || shown.get(0) == nativeBatch.get(0)),
                        "Preserve native picks outside pinned prefixes");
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
            if (pins.stream().anyMatch(t -> t.regionMatches(true, 0, key, 0, 3))) continue;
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
        if (!pins.isEmpty()) testPins(pins);
        System.out.println(ApprovedTerms.WORDS.length + " terms, " + prefixes + " matching prefixes, collision and editor checks passed");
    }
    private static void testPins(List<String> pins) {
        String domain = pins.get(0), key = domain.substring(0, 3), longer = domain.substring(0, 4);
        Editor e = new Editor();
        EditorInfo prose = field(1);
        e.before = "Message " + key;
        List<oqg> nativeBatch = new ArrayList<>(batch(key));
        // The real strip sorts by position before rendering.
        nativeBatch.get(0).l = -1;
        for (String term : pins) nativeBatch.add(nativeWord(term, false));
        List<oqg> result = AsiVocabulary.offer(nativeBatch, nativeBatch.get(1), prose, e);
        List<oqg> rendered = new ArrayList<>(result);
        rendered.sort((a, b) -> Integer.compare(a.l, b.l));
        for (int i = 0; i < pins.size(); i++) {
            check(pins.get(i).contentEquals(rendered.get(i).a), "Visible slot or casing");
            String exact = pins.get(i);
            check(result.stream().filter(c -> exact.contentEquals(c.a)).count() == 1, "Duplicate pin");
            pvx replacement = AsiVocabulary.replacement(rendered.get(i), prose, e);
            check(replacement.left == key.length() && replacement.text.toString().equals(exact), "Tap casing");
        }
        check(e.before.equals("Message " + key), "Suggestions edited the draft before a tap");

        for (int type : new int[]{1, 0x21, 0xd1}) {
            EditorInfo info = field(type);
            for (String name : new String[]{"paul@", "paul+work@", "paul@east."}) {
                for (String raw : new String[]{key, longer, longer.toUpperCase(Locale.ROOT)}) {
                    e.before = name + raw;
                    e.after = ".com";
                    for (String literal : new String[]{raw, name + raw}) {
                        List<oqg> addressBatch = new ArrayList<>(batch(literal));
                        for (String t : pins) addressBatch.add(nativeWord(t, false));
                        List<oqg> offered = AsiVocabulary.offer(addressBatch, addressBatch.get(2), info, e);
                        check(domain.contentEquals(offered.get(0).a), "Domain is first");
                        for (int i = 1; i < pins.size(); i++) {
                            String spelled = pins.get(i);
                            check(offered.stream().noneMatch(c -> spelled.contentEquals(c.a)), "Brand in email");
                        }
                        pvx change = AsiVocabulary.replacement(offered.get(0), info, e);
                        check(change.left == raw.length() && change.right == 0 && !change.forward && !change.autoSpace,
                                "Exact domain-only tap");
                        String address = e.before.substring(0, e.before.length() - change.left) + change.text + e.after;
                        check(address.equals(name + domain + ".com"), "Address or following text damaged");
                    }
                }
            }
        }
        e.before = "user@" + key;
        e.after = "";
        List<oqg> pinnedOnly = AsiVocabulary.offer(Collections.emptyList(), null, prose, e);
        check(pinnedOnly.size() == 1 && domain.contentEquals(pinnedOnly.get(0).a), "Empty native page");
        oqg stale = pinnedOnly.get(0);
        e.before = "user " + key;
        check(AsiVocabulary.replacement(stale, prose, e) == null, "Address changed to prose at same cursor");
        check(AsiVocabulary.offer(batch(key), null, prose, e).get(1).a.equals(pins.get(1)), "Prose after address");
        EditorInfo addressField = field(0x21);
        e.before = key;
        check(AsiVocabulary.showPins(addressField, e, false) && e.displayed.size() == 1, "Address editor without decoder");
        e.before = "hello";
        check(!AsiVocabulary.showPins(addressField, e, true) && e.displayed.isEmpty(), "Stale fallback chip");
        for (String ordinary : new String[]{key.substring(0, 2), "x" + key, key + "zzzz"}) {
            e.before = ordinary;
            List<oqg> nativeWords = batch(ordinary);
            check(AsiVocabulary.offer(nativeWords, null, prose, e) == nativeWords, "Unrelated word");
        }
        e.before = "user@" + key;
        e.after = "s";
        check(AsiVocabulary.offer(Collections.emptyList(), null, prose, e).isEmpty(), "Inside existing domain");
        e.after = ""; e.selected = true;
        check(AsiVocabulary.offer(Collections.emptyList(), null, prose, e).isEmpty(), "Selected text");
        e.selected = false;
        for (int type : new int[]{0x81, 0x80021, 0xe1}) {
            int reads = e.reads;
            check(AsiVocabulary.offer(Collections.emptyList(), null, field(type), e).isEmpty() && e.reads == reads,
                    "Protected editor");
        }
    }

}

// Test doubles for the binary host interface. These are excluded from release classes.
final class oqf { public static oqf b = new oqf(); }
final class oqg { public int l; public CharSequence a; public Object m; public oqf e; }
final class oqd {
    public int l; public CharSequence a;
    public Object m;
    public oqg a() { oqg item = new oqg(); item.a = a; item.l = l; item.m = m; return item; }
}
interface oqw { void a(java.util.List<oqg> picks, oqg highlighted, boolean more); oxh gc(int left, int right, int flags); }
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
