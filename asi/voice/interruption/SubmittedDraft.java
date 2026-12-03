package local.gboard.asi;

import android.os.Build;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.SurroundingText;

/** Read the smallest useful editor snapshot. Unavailable and empty are different outcomes. */
final class SubmittedDraft {
    enum State { EMPTY, HAS_TEXT, UNKNOWN }

    static boolean messageComposer(EditorInfo info) {
        if (info == null || (info.inputType & InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT)
            return false;
        int variation = info.inputType & InputType.TYPE_MASK_VARIATION;
        if (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) return false;
        return (info.imeOptions & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_SEND
                || "com.google.android.apps.messaging".equals(info.packageName)
                || "com.anthropic.claude".equals(info.packageName)
                || "com.openai.chatgpt".equals(info.packageName);
    }

    static State read(InputConnection input) {
        if (input == null) return State.UNKNOWN;
        try {
            ExtractedTextRequest request = new ExtractedTextRequest();
            request.hintMaxChars = 8;
            ExtractedText t = input.getExtractedText(request, 0);
            if (t != null && t.text != null) {
                if (t.text.length() > 0 || t.startOffset > 0 || t.selectionStart > 0 || t.selectionEnd > 0)
                    return State.HAS_TEXT;
                if (t.startOffset == 0 && t.selectionStart == 0 && t.selectionEnd == 0
                        && t.partialStartOffset < 0) return State.EMPTY;
            }
            if (Build.VERSION.SDK_INT >= 31) return surrounding(input);
        } catch (RuntimeException unavailable) { /* The old connection may already be inactive. */ }
        return State.UNKNOWN;
    }

    private static State surrounding(InputConnection input) {
        SurroundingText t = input.getSurroundingText(1, 1, 0);
        if (t == null || t.getText() == null) return State.UNKNOWN;
        if (t.getText().length() > 0 || t.getOffset() > 0) return State.HAS_TEXT;
        return t.getSelectionStart() == 0 && t.getSelectionEnd() == 0 && t.getOffset() == 0
                ? State.EMPTY : State.UNKNOWN;
    }
}
