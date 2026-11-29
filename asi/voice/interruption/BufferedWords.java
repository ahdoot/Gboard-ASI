package local.gboard.asi;

import java.util.ArrayDeque;

/** Recognizer partials replace one another until a final closes the utterance. */
final class BufferedWords {
    interface RecoveryWriter { boolean write(String words, String undelivered, boolean continuingPreview); }
    interface Writer { boolean write(String text, boolean complete); }
    private final ArrayDeque<String> finals = new ArrayDeque<>();
    private String partial = "";
    private boolean receivedPartial;
    private DeliveredWords delivered;
    private boolean alreadyFinal, firstShortPartial;
    private String comparedRaw, comparedRemaining;

    void interrupted(String preview) {
        delivered = preview.isEmpty() ? null : new DeliveredWords(preview);
        alreadyFinal = false;
        firstShortPartial = false;
        comparedRaw = null;
    }

    boolean needsResetCheck() {
        return delivered == null && !firstShortPartial;
    }

    void composerCleared(String lastCommitted) {
        if (delivered == null && !lastCommitted.isEmpty()) {
            delivered = new DeliveredWords(lastCommitted);
            alreadyFinal = true;
            comparedRaw = null;
        }
    }

    private String remaining(String raw) {
        if (raw.equals(comparedRaw)) return comparedRemaining;
        String formatted = SpokenPunctuation.format(raw);
        comparedRemaining = delivered == null || (alreadyFinal && firstShortPartial)
                ? formatted : delivered.remaining(formatted, alreadyFinal);
        comparedRaw = raw;
        return comparedRemaining;
    }

    boolean hasRecovery() {
        boolean first = true;
        for (String text : finals) {
            if (first ? !remaining(text).isEmpty() : !text.isEmpty()) return true;
            first = false;
        }
        return receivedPartial && (first ? !remaining(partial).isEmpty() : !partial.isEmpty());
    }

    boolean recover(RecoveryWriter writer) {
        return replay((raw, complete) -> {
            String delta = remaining(raw);
            return delta.isEmpty() || writer.write(SpokenPunctuation.format(raw), delta, delivered != null && !alreadyFinal);
        }, true);
    }

    void update(String text, boolean complete) {
        if (!text.isEmpty()) {
            if (finals.isEmpty() && !receivedPartial && !complete) {
                firstShortPartial = DeliveredWords.shortPartial(text);
                comparedRaw = null;
            }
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
            // The next utterance is new speech, even if the user deliberately repeats a sentence.
            delivered = null;
            comparedRaw = null;
        }
        if (receivedPartial && !writer.write(partial, finishing)) return false;
        partial = "";
        receivedPartial = false;
        delivered = null;
        comparedRaw = null;
        return true;
    }

    boolean hasText() {
        if (receivedPartial) return true;
        for (String text : finals) if (!text.isEmpty()) return true;
        return false;
    }
}
