package local.gboard.asi;

import android.inputmethodservice.InputMethodService;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.SurroundingText;
import java.lang.reflect.Proxy;

/** Editor integration cases for the keypad repeat. Runs on a JVM with Android test doubles. */
public final class NumericBackspaceTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static final class Ime extends InputMethodService {
        final EditorInfo info = new EditorInfo();
        String text;
        int from, to, reads, backspaces, edits, depth;
        boolean reject, privateText, unavailable, legacy, composing, switchOnRead;
        InputConnection editor;

        Ime(String text, int type, int cursor) {
            this.text = text;
            from = to = cursor;
            info.inputType = type;
            editor = (InputConnection) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{InputConnection.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getSurroundingText":
                        read();
                        if (legacy || unavailable) return null;
                        int offset = Math.max(0, from - (int) args[0]);
                        return new SurroundingText(this.text.substring(offset, to), from - offset, to - offset, offset);
                    case "getSelectedText":
                        read();
                        return unavailable || from == to ? null : this.text.substring(from, to);
                    case "getTextBeforeCursor":
                        read();
                        return unavailable ? null : this.text.substring(Math.max(0, from - (int) args[0]), from);
                    case "beginBatchEdit": depth++; return true;
                    case "endBatchEdit": depth--; return true;
                    case "finishComposingText": composing = false; return true;
                    case "commitText":
                        check(depth == 1 && !composing && "".contentEquals((CharSequence) args[0]), "Selection editing");
                        if (!reject) remove(from, to);
                        return !reject;
                    case "deleteSurroundingText":
                        check(depth == 1 && !composing && (int) args[1] == 0 && from == to, "Deletion range");
                        if (!reject) remove(from - (int) args[0], to);
                        return !reject;
                    default: throw new AssertionError(method.getName());
                }
            });
        }

        void read() {
            reads++;
            check(!privateText, "Read a protected field");
            if (switchOnRead) editor = null;
        }

        void remove(int start, int end) {
            text = text.substring(0, start) + text.substring(end);
            from = to = start;
            edits++;
        }

        @Override public EditorInfo getCurrentInputEditorInfo() { return info; }
        @Override public InputConnection getCurrentInputConnection() { return editor; }
        @Override public void sendDownUpKeyEvents(int code) {
            check(code == KeyEvent.KEYCODE_DEL, "Expected one backspace");
            backspaces++;
            if (from != to || from > 0) remove(from == to ? from - 1 : from, to);
        }

        boolean repeat(boolean digit) {
            boolean consumed = NumericBackspace.repeat(this, digit);
            check(depth == 0, "Unbalanced batch");
            return consumed;
        }
    }

    public static void main(String[] args) {
        String phone = "(202) 555-0147";
        for (String value : new String[]{phone, "+1 " + phone, "202-555-0147", "202\u2011555\u20110147", "１２３４"}) {
            Ime ime = new Ime(value, 3, value.length());
            check(ime.repeat(false) && ime.text.isEmpty() && ime.edits == 1, "Formatted phone at end");
            check(ime.repeat(false) && ime.edits == 1, "Empty repeat");
        }
        Ime middle = new Ime(phone, 3, phone.indexOf("0147"));
        check(middle.repeat(false) && middle.text.equals("0147"), "Keep right of cursor");

        Ime selection = new Ime(phone, 3, 6);
        selection.to = 9;
        check(selection.repeat(false) && selection.text.equals("(202) -0147"), "Keep both sides of selection");

        for (int type : new int[]{2, 0x1002, 0x2002, 4}) {
            Ime number = new Ime("-12,345.67", type, 10);
            number.legacy = true;
            check(number.repeat(false) && number.text.isEmpty(), "Numeric editor / legacy reads");
        }
        Ime parts = new Ime("555-0100;123", 3, 12);
        check(parts.repeat(false) && parts.text.equals("555-0100;"), "Stop at dial wait separator");
        Ime digitPanel = new Ime("ref 123 next", 1, 7);
        digitPanel.composing = true;
        check(digitPanel.repeat(true) && digitPanel.text.equals("ref  next"), "Manual digit panel");
        Ime normal = new Ime("ordinary word", 1, 13);
        check(!normal.repeat(false) && normal.reads == 0, "Normal keyboard");
        check(!normal.repeat(true) && normal.edits == 0, "Native word deletion in text");

        for (int type : new int[]{0x12, 0x81, 0x91, 0xe1, 0}) {
            Ime secret = new Ime("1234", type, 4);
            secret.privateText = true;
            check(secret.repeat(true) && secret.text.equals("123") && secret.reads == 0, "Private fallback");
        }
        for (boolean unavailable : new boolean[]{true, false}) {
            Ime restrictive = new Ime("1234", 2, 4);
            restrictive.unavailable = unavailable;
            restrictive.reject = true;
            check(restrictive.repeat(false) && restrictive.text.equals("123") && restrictive.backspaces == 1,
                    "Unavailable context or rejected edit");
        }
        Ime stale = new Ime("1234", 3, 4);
        stale.switchOnRead = true;
        check(stale.repeat(false) && stale.edits == 0, "Connection changed during read");
        System.out.println("Numeric backspace editor checks passed");
    }
}
