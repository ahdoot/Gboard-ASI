package local.gboard.asi;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;

public final class OriginTaskTest {
    private static int task(String dump, int display, int user) throws IOException {
        return OriginApp.focusedTask(new BufferedReader(new StringReader(dump)), display, user, "example.editor");
    }

    private static String window(String dump) throws IOException {
        return OriginApp.readFocus(new BufferedReader(new StringReader(dump)), 0, 0, "example.editor").window;
    }

    public static void main(String[] args) throws Exception {
        String primary = "  Display: mDisplayId=0\n mFocusedApp=ActivityRecord{123 u0 example.editor/.Draft t33}\n";
        String secondary = "  Display: mDisplayId=4 (organized)\n"
                + " mFocusedApp=ActivityRecord{456 u10 example.editor/.Draft t1000081 d4}\n";
        String originWindow = " mCurrentFocus=Window{a123 u0 example.editor/.Draft}\n";
        assert "a123".equals(window(primary + originWindow + secondary));
        assert window(primary + originWindow.replace("example.editor/", "calendar.alert/")) == null;
        assert window(primary + originWindow.replace("u0", "u10")) == null;
        assert window(primary + " mCurrentFocus=null\n") == null;
        assert window(primary + originWindow + " mTopFocusedDisplayId=4\n") == null;
        assert window(primary + secondary + originWindow) == null;
        assert task(primary + secondary, 0, 0) == 33;
        assert task(primary + secondary, 4, 10) == 1000081;
        assert task(primary + secondary, 4, 0) == -1;
        assert task(secondary + primary, 0, 0) == 33;
        assert task(primary + secondary, 3, 10) == -1;
        assert task(primary.replace("example.editor/", "example.editor.clone/"), 0, 0) == -1;
        assert task(secondary.replace(" d4}", " d0}"), 4, 10) == -1;
        assert task(primary.replace("t33}", "t33 f}}"), 0, 0) == -1;
        assert task(primary.replace("t33}", "t-1}"), 0, 0) == -1;
        assert task(primary.replace("t33}", "t99999999999999}"), 0, 0) == -1;
        assert task("Display: mDisplayId=0\n mFocusedApp=null\n" + secondary, 0, 0) == -1;
    }
}
