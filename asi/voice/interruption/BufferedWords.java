package local.gboard.asi;

import java.util.ArrayDeque;

/** Recognizer partials replace one another until a final closes the utterance. */
final class BufferedWords {
    interface Writer { boolean write(String text, boolean complete); }
    private final ArrayDeque<String> finals = new ArrayDeque<>();
    private String partial = "";
    private boolean receivedPartial;

    void update(String text, boolean complete) {
        if (!text.isEmpty()) {
            partial = text;
            receivedPartial = true;
        }
        if (complete) {
            // Even an empty final has meaning when the draft already contains a live preview.
            finals.addLast(partial);
            partial = "";
            receivedPartial = false;
        }
    }

    boolean replay(Writer writer, boolean finishing) {
        while (!finals.isEmpty()) {
            if (!writer.write(finals.peekFirst(), true)) return false;
            finals.removeFirst();
        }
        if (receivedPartial && !writer.write(partial, finishing)) return false;
        partial = "";
        receivedPartial = false;
        return true;
    }

    boolean hasText() {
        if (receivedPartial) return true;
        for (String text : finals) if (!text.isEmpty()) return true;
        return false;
    }
}
