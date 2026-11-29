package local.gboard.asi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class InterruptionBufferTest {
    private static void check(boolean value) { if (!value) throw new AssertionError(); }

    public static void main(String[] args) {
        DraftWindow draft = new DraftWindow("Meet ", " tomorrow", 5, false);
        draft.wrote("at two", false);
        draft.wrote("at noon", true);
        check(draft.matches(12, "Meet at noon", " tomorrow"));
        check(!draft.matches(11, "Meet at noo", "n tomorrow"));
        check(!draft.matches(12, "Meet at noon", " next week"));
        check(!draft.matches(12, "Send at noon", " tomorrow"));
        DraftWindow selection = new DraftWindow("a", "b", 1, true);
        check(!selection.matches(1, "a", "b"));
        selection.wrote("x", true);
        check(selection.matches(2, "ax", "b"));

        BufferedWords buffer = new BufferedWords();
        buffer.update("a", false);
        buffer.update("a box", false);
        buffer.update("a box", true);
        buffer.update("bring", false);
        buffer.update("", true);
        buffer.update("tomorrow", false);
        List<String> writes = new ArrayList<>();
        check(!buffer.replay((text, complete) -> {
            if (!writes.isEmpty()) return false;
            writes.add(text);
            return true;
        }, false));
        check(buffer.replay((text, complete) -> {
            writes.add(text + (complete ? "!" : "~"));
            return true;
        }, false));
        check(writes.equals(Arrays.asList("a box", "bring!", "tomorrow~")));
        check(!buffer.hasText());
        check(buffer.replay((text, complete) -> { throw new AssertionError(); }, false));

        buffer.update("last partial", false);
        check(buffer.replay((text, complete) -> complete && text.equals("last partial"), true));
        buffer.update("", true);
        check(!buffer.hasText());
        check(buffer.replay((text, complete) -> complete && text.isEmpty(), false));
        System.out.println("Draft matching, partial revisions, finalization, failed writes and one-time replay passed");
    }
}
