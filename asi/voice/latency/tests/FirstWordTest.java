package local.gboard.asi;

import android.view.inputmethod.ExtractedText;
import java.util.Objects;
import java.util.Random;

/** Exercises startup timing at 16 kHz and the cursor lookup used by both engines. */
public final class FirstWordTest {
    static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual))
            throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    static ExtractedText field(String text, int offset, int start, int end) {
        ExtractedText f = new ExtractedText();
        f.text = text;
        f.startOffset = offset;
        f.selectionStart = start;
        f.selectionEnd = end;
        f.partialStartOffset = -1;
        f.partialEndOffset = -1;
        return f;
    }

    static void cursor() {
        equal(null, InitialCursor.preceding(null));
        equal(null, InitialCursor.preceding(field(null, 0, 0, 0)));
        equal(-1, InitialCursor.preceding(field("", 0, 0, 0)));
        equal(-1, InitialCursor.preceding(field("draft", 0, 0, 5)));
        equal(null, InitialCursor.preceding(field("draft", 20, 0, 0)));
        equal((int)'a', InitialCursor.preceding(field("draft", 20, 3, 5)));
        equal((int)'a', InitialCursor.preceding(field("draft", 20, 5, 3)));
        equal((int)'t', InitialCursor.preceding(field("draft", 0, 5, 5)));
        equal((int)' ', InitialCursor.preceding(field("draft ", 0, 6, 6)));
        equal((int)'。', InitialCursor.preceding(field("文。", 0, 2, 2)));
        equal(0x1f642, InitialCursor.preceding(field("a\ud83d\ude42", 0, 3, 3)));
        equal(null, InitialCursor.preceding(field("a\ud83d\ude42", 0, 2, 2)));
        equal(null, InitialCursor.preceding(field("\ude42", 2, 1, 1)));
        equal(null, InitialCursor.preceding(field("draft", -1, 1, 1)));
        equal(null, InitialCursor.preceding(field("draft", 0, -1, 0)));
        equal(null, InitialCursor.preceding(field("draft", 0, 1, 9)));
        ExtractedText partial = field("draft", 0, 1, 1);
        partial.partialStartOffset = 0;
        partial.partialEndOffset = 2;
        equal(null, InitialCursor.preceding(partial));
    }

    static void capture(boolean shortReads) {
        InitialAudioReads reads = new InitialAudioReads();
        Random random = new Random(9116);
        int captured = 0, blocks = 0, checks = 0;
        while (captured < 16000 * 12) {
            int size = reads.nextSize();
            equal(captured < 10240 ? Math.min(160, 10240 - captured) : 640, size);
            int actual = shortReads ? 1 + random.nextInt(size) : size;
            captured += actual;
            if (reads.recorded(actual)) checks++;
            equal(captured / 5120, checks);
            blocks++;
            if (!shortReads && captured == 10240) equal(64, blocks);
        }
        if (!shortReads) equal(48, blocks - captured / 640);
    }

    public static void main(String[] args) {
        cursor();
        capture(false);
        capture(true);
        System.out.println("PASS: cursor context, Unicode, selection, partial editor fallback, " +
                "startup/steady blocks, full and short reads, route-check cadence");
    }
}
