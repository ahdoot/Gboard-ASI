package local.gboard.asi;

import java.util.concurrent.atomic.AtomicReference;

/**
 * One producer (the recognizer) schedules callbacks on one consumer (the editor).
 * Keep the first preview and every final in order. An intermediate preview which
 * has already been superseded needn't touch the editor. Each runnable keeps its own
 * queue position relative to focus changes, manual keystrokes and the stop action.
 */
final class LivePreviews {
    private AtomicReference<Runnable> intermediate;

    Runnable delivery(Runnable words, boolean complete) {
        if (complete) {
            if (intermediate != null) intermediate.set(null);
            newPhrase();
            return words;
        }
        if (intermediate == null) {
            intermediate = new AtomicReference<>();
            return words;
        }
        AtomicReference<Runnable> phrase = intermediate;
        phrase.set(words);
        return () -> {
            if (phrase.compareAndSet(words, null)) words.run();
        };
    }

    // A decoder reset can follow an empty endpoint, with no final-text callback.
    // Leave that phrase's last queued preview available at its original position.
    void newPhrase() {
        intermediate = null;
    }
}
