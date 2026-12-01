package local.gboard.asi;

import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.SurroundingText;

/** Handles a soft delete-word repeat in an editor using the numeric or telephone keypad. */
public final class NumericBackspace {
    private static final int LOOK_BEHIND = 128;

    private NumericBackspace() {}

    public static boolean repeat(InputMethodService ime, boolean digitLayout) {
        EditorInfo info = ime.getCurrentInputEditorInfo();
        if (info == null) return false;
        int type = info.inputType;
        int kind = type & InputType.TYPE_MASK_CLASS;
        boolean phone = kind == InputType.TYPE_CLASS_PHONE;
        boolean numeric = kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_DATETIME;
        if (!phone && !numeric && !digitLayout) return false;
        InputConnection editor = ime.getCurrentInputConnection();
        if (editor == null) return true;
        int variation = type & InputType.TYPE_MASK_VARIATION;
        boolean secret = (kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
                || (kind == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD));
        if (secret || kind == InputType.TYPE_NULL) {
            backspace(ime, editor);
            return true;
        }
        CharSequence before = null;
        boolean selected = false;
        if (Build.VERSION.SDK_INT >= 31) {
            SurroundingText text = editor.getSurroundingText(LOOK_BEHIND, 0, 0);
            if (text != null) {
                int start = text.getSelectionStart(), end = text.getSelectionEnd();
                selected = start != end;
                if (!selected && start >= 0 && start <= text.getText().length()) {
                    before = text.getText().subSequence(0, start);
                }
            }
        }
        if (!selected && before == null) {
            CharSequence selection = editor.getSelectedText(0);
            selected = selection != null && selection.length() != 0;
            if (!selected) before = editor.getTextBeforeCursor(LOOK_BEHIND, 0);
        }
        if (ime.getCurrentInputConnection() != editor) return true;
        if (selected) {
            // A surrounding-text delete would skip the selection and remove its neighbor.
            erase(ime, editor, 0);
            return true;
        }
        if (before == null) {
            backspace(ime, editor);
            return true;
        }
        if (before.length() == 0) return true;
        int count = entryLength(before, phone);
        // The digit panel can also be opened in prose. Let the normal word handler
        // handle words and punctuation when no numeric entry ends at the cursor.
        if (count == 0 && !phone && !numeric) return false;
        if (count == 0) backspace(ime, editor);
        else erase(ime, editor, count);
        return true;
    }

    private static void erase(InputMethodService ime, InputConnection editor, int count) {
        editor.beginBatchEdit();
        boolean applied;
        try {
            // Android excludes an active composing span from deleteSurroundingText.
            editor.finishComposingText();
            applied = count == 0 ? editor.commitText("", 1) : editor.deleteSurroundingText(count, 0);
        } finally {
            editor.endBatchEdit();
        }
        if (!applied) backspace(ime, editor);
    }

    private static void backspace(InputMethodService ime, InputConnection editor) {
        if (ime.getCurrentInputConnection() == editor) ime.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
    }

    static int entryLength(CharSequence text, boolean phone) {
        int end = text.length(), start = end;
        boolean hasDigit = false;
        while (start > 0) {
            int c = Character.codePointBefore(text, start);
            boolean digit = Character.isDigit(c);
            boolean format = c == '+' || c == '-' || c == '.' || c == '\u2212'
                    || c == '\u2010' || c == '\u2011' || c == '\u00a0' || c == '\u202f';
            boolean separator = phone ? c == '(' || c == ')' || c == ' ' || c == '#' || c == '*'
                    : c == ',' || c == '/' || c == ':' || c == '\u066b' || c == '\u066c';
            if (!digit && !format && !separator) break;
            hasDigit |= digit;
            start -= Character.charCount(c);
        }
        if (!hasDigit) return 0;
        // Leave the space between a text label and its phone number in place.
        while (start < end && Character.isSpaceChar(text.charAt(start))) start++;
        return end - start;
    }
}
