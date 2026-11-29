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
        String sent = "Use your phone exactly how you would like";
        buffer.interrupted("A longer draft. " + sent);
        buffer.update(sent.toLowerCase() + ".", true);
        check(!buffer.hasRecovery());
        check(buffer.recover((words, delta, preview) -> { throw new AssertionError("sent tail"); }));

        buffer.interrupted(sent);
        buffer.update(sent + " tomorrow", false);
        check(buffer.hasRecovery());
        buffer.update(sent, false);
        check(!buffer.hasRecovery());
        buffer.update(sent + " after lunch", true);
        buffer.update("after lunch", true);
        List<String> recovered = new ArrayList<>();
        check(!buffer.recover((words, delta, preview) -> {
            if (!recovered.isEmpty()) return false;
            check(preview);
            recovered.add(delta);
            return true;
        }));
        check(buffer.recover((words, delta, preview) -> {
            check(!preview);
            recovered.add(delta);
            return true;
        }));
        check(recovered.equals(Arrays.asList("after lunch", "after lunch")));

        buffer.interrupted("");
        buffer.update(sent, true);
        check(buffer.hasRecovery());
        buffer.composerCleared("Earlier sentence. " + sent);
        check(!buffer.hasRecovery());
        check(buffer.recover((words, delta, preview) -> { throw new AssertionError("late final"); }));
        buffer.interrupted("");
        buffer.composerCleared(sent);
        buffer.update("use", false);
        buffer.update(sent, true);
        check(buffer.recover((words, delta, preview) -> delta.equals(sent)));
        buffer.interrupted("Send three pallets");
        buffer.update("three pallets, then call Soltan.", true);
        check(buffer.recover((words, delta, preview) -> delta.equals("then call Soltan.")));
        buffer.interrupted("ship two boxes");
        buffer.update("ship tomorrow morning", true);
        check(buffer.recover((words, delta, preview) -> delta.equals("ship tomorrow morning")));
        buffer.interrupted("今天");
        buffer.update("今天下午", true);
        check(buffer.recover((words, delta, preview) -> delta.equals("下午")));
        buffer.interrupted("send the boxes");
        buffer.update("send the boxes comma please", true);
        check(buffer.recover((words, delta, preview) -> delta.equals("please")));
        System.out.println("Draft matching, partial revisions, finalization, failed writes and one-time replay passed");
    }
}
