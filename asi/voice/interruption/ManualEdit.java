package local.gboard.asi;

import android.inputmethodservice.InputMethodService;
import android.view.KeyEvent;

/** Handoff at the keyboard event dispatcher, before a key can replace the ASR composition. */
public final class ManualEdit {
    private static final int ALPHABET = -0x273b;
    private static final int PLAIN_TEXT = -0x2719;
    private static final int SHORT_TEXT = -0x272b;
    private static final int DELETE_WORD = -0x2795;
    private static final int DELETE_WORD_OR_PUNCTUATION = -0x2796;
    private static final int PREEMPTIVE_DECODE = -0x4e23;

    private ManualEdit() {}

    public static boolean beforeKey(InputMethodService ime, int code, KeyEvent hardware) {
        AsiVoice voice = AsiVoice.visible;
        if (voice == null || voice.ime != ime || voice.editor == null || voice.phrase == null
                || voice.phrase.editor != voice.editor) return false;  // Detached dictation uses a journal.
        if (hardware != null && hardware.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (code != PREEMPTIVE_DECODE && !editsText(code, hardware)) return false;
        if (voice.editor != ime.getCurrentInputConnection()) return false;

        // This speculative touch-down can start decoder work before the real letter.
        // Ignore only the speculation. A canceled touch must leave dictation running.
        if (code == PREEMPTIVE_DECODE) return true;

        // end() invalidates queued recognizer callbacks and finishes the existing
        // composing region synchronously in the dispatch path. The host owns the key.
        voice.graceEnd();
        return false;
    }

    private static boolean editsText(int code, KeyEvent hardware) {
        switch (code) {
            case ALPHABET:
            case PLAIN_TEXT:
            case SHORT_TEXT:
            case DELETE_WORD:
            case DELETE_WORD_OR_PUNCTUATION:
            case KeyEvent.KEYCODE_DEL:
            case KeyEvent.KEYCODE_FORWARD_DEL:
            case KeyEvent.KEYCODE_SPACE:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_COMMA:
            case KeyEvent.KEYCODE_PERIOD:
            case KeyEvent.KEYCODE_APOSTROPHE:
                return true;
            default:
                return (code >= KeyEvent.KEYCODE_A && code <= KeyEvent.KEYCODE_Z)
                        || (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9)
                        || (code >= KeyEvent.KEYCODE_NUMPAD_0 && code <= KeyEvent.KEYCODE_NUMPAD_9)
                        || (hardware != null && hardware.isPrintingKey()
                            && !hardware.isCtrlPressed() && !hardware.isMetaPressed());
        }
    }
}
