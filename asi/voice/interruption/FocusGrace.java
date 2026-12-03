package local.gboard.asi;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.Annotation;
import android.text.SpannableString;
import android.text.Spanned;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.*;
import java.util.UUID;

/** Runs on the IME main thread. Only the recognizer survives a focus transition. */
public final class FocusGrace {
    private static final int GRACE_MS = 15000, RECOVERY_MS = 120000;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static int serial;
    private static volatile FocusGrace session;
    private static AsiVoice chipPress;
    private static long lastDownTime = -10000;
    private static float lastDownX, lastDownY;
    private final int number = ++serial;
    private final String marker = UUID.randomUUID().toString();
    private final AsiVoice owner;
    private final OriginApp origin;
    private final java.lang.ref.WeakReference<EditorInfo> originalInfo;
    private final int field, type;
    private final boolean chat;
    private boolean delivered, submitted, foreignEditor;
    private int detachGeneration;
    private long detachedAt;
    private final Runnable resetCheck = () -> checkReset();
    private final Runnable missingCheck = () -> checkMissingEditor();
    private final DictatedText original;
    private final Journal journal = new Journal();
    private final FloatingMic floatingMic;
    private DraftWindow window;
    private boolean detached, ended, requested, registered, returning;
    private boolean returnRequested;
    private long deadline;
    private PowerManager.WakeLock displayLock;
    private final Runnable renewDisplay = () -> keepDisplayOn();
    private String candidate = "", lastPreview = "", lastCommitted = "", detachedPreview = "";
    private final Runnable returnHint = this::hintOriginalField;
    private final Runnable expireMic = () -> endCapture();
    private final Runnable expireText = () -> clear();
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { discard(); }
    };

    private final class Journal extends DictatedText {
        final BufferedWords words = new BufferedWords();
        Journal() { super(null, -1, -1); }
        private boolean update(String text, boolean complete) {
            if (!words.hasText() && !text.isEmpty() && AsiVoice.visible != null)
                observeClearedDraft(AsiVoice.visible);
            boolean offered = words.hasRecovery();
            words.update(text, complete);
            floatingMic.heard(text);
            if (offered != words.hasRecovery() && AsiVoice.visible != null) AsiVoice.visible.graceRefresh();
            return true;
        }
        @Override boolean partial(String s) { return update(s, false); }
        @Override boolean finish(String s) { return update(s, true); }
        @Override void keep() {}
        @Override boolean hasPreview() { return words.hasText(); }
        @Override boolean ownsPreview(int a, int b) { return false; }
        @Override boolean acceptsSelection(int a, int b, int c, int d) { return true; }
    }

    private FocusGrace(AsiVoice v, ExtractedText initial) {
        owner = v;
        boolean recentTap = SystemClock.uptimeMillis() - lastDownTime < 1000;
        floatingMic = new FloatingMic(recentTap ? lastDownX : Float.NaN,
                recentTap ? lastDownY : Float.NaN);
        original = v.phrase;
        EditorInfo info = v.ime.getCurrentInputEditorInfo();
        originalInfo = new java.lang.ref.WeakReference<>(info);
        origin = new OriginApp(v.ime, info.packageName);
        field = info.fieldId;
        type = info.inputType;
        chat = SubmittedDraft.messageComposer(info);
        if (valid(initial)) {
            int a = Math.min(initial.selectionStart, initial.selectionEnd);
            int b = Math.max(initial.selectionStart, initial.selectionEnd);
            window = new DraftWindow(left(initial, a), right(initial, b),
                    initial.startOffset + a, a != b);
        }
    }

    private static boolean valid(ExtractedText t) {
        return t != null && t.text != null && t.startOffset >= 0 && t.selectionStart >= 0
                && t.selectionEnd >= 0 && Math.max(t.selectionStart, t.selectionEnd) <= t.text.length();
    }
    private static String left(ExtractedText t, int i) {
        return t.text.subSequence(Math.max(0, i - DraftWindow.SIZE), i).toString();
    }
    private static String right(ExtractedText t, int i) {
        return t.text.subSequence(i, Math.min(t.text.length(), i + DraftWindow.SIZE)).toString();
    }
    private static boolean unlocked(Context c) {
        return c.getSystemService(PowerManager.class).isInteractive()
                && !c.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    public static void started(AsiVoice v, ExtractedText initial) {
        if (session != null) session.discard();
        if (v.ime.getCurrentInputEditorInfo() == null || !unlocked(v.ime)) return;
        FocusGrace s = new FocusGrace(v, initial);
        session = s;
        v.ime.registerReceiver(s.screen, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        s.registered = true;
        s.keepDisplayOn();
        // Audio capture is already running. Holding the button never arms background listening.
        main.post(() -> { if (session == s && !s.ended && v.touch.press.pointer() < 0) armed(v); });
    }

    // The keyboard has no foreground Activity and its window disappears during the grace period.
    // This level permits dimming and never wakes a locked phone. Bound each acquisition so even
    // a stalled recognizer/IME thread cannot hold the display indefinitely without a renewal.
    @SuppressWarnings("deprecation")
    private void keepDisplayOn() {
        if (session != this || ended || owner.stopping || owner.editor == null || !unlocked(owner.ime)) {
            releaseDisplay();
            return;
        }
        PowerManager power = owner.ime.getSystemService(PowerManager.class);
        if (displayLock == null && power.isWakeLockLevelSupported(PowerManager.SCREEN_DIM_WAKE_LOCK)) {
            displayLock = power.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "GboardASI:Dictation");
            displayLock.setReferenceCounted(false);
        }
        if (displayLock == null) {
            owner.chip.setKeepScreenOn(true);
            return;
        }
        displayLock.acquire(120000L);
        main.postDelayed(renewDisplay, 60000L);
    }

    private void releaseDisplay() {
        main.removeCallbacks(renewDisplay);
        owner.chip.setKeepScreenOn(false);
        if (displayLock != null && displayLock.isHeld()) displayLock.release();
        displayLock = null;
    }

    public static void armed(AsiVoice v) {
        FocusGrace s = session;
        if (s == null || s.owner != v || s.requested || v.stopping || s.ended || s.detached
                || v.held || v.touch.press.pointer() >= 0 || !unlocked(v.ime)) return;
        s.requested = DictationMicService.prepare(v.ime, s.number);
        if (s.requested) {
            if (android.provider.Settings.canDrawOverlays(v.ime)) s.origin.capture(v.chip.getDisplay());
            s.floatingMic.watch(v.chip);
        }
    }

    static int id() { return session != null && !session.ended && session.requested ? session.number : 0; }
    static boolean away() { return session != null && session.detached && !session.ended; }
    static void stop(int id) {
        if (session != null && session.number == id) session.endCapture();
    }
    static void floatingTap(int id) {
        FocusGrace s = session;
        if (s == null || s.number != id || !s.detached || s.ended || !s.requested) return;
        if (!unlocked(s.owner.ime)) { s.discard(); return; }
        long now = SystemClock.elapsedRealtime();
        if (s.returnRequested || now >= s.deadline) { s.endCapture(); return; }
        s.returnRequested = true;
        s.floatingMic.returnRequested();
        if (s.origin.resume(s.owner.ime)) {
            // Android can silently ignore a request if the user has since dismissed the task.
            main.postDelayed(s.returnHint, 1500L);
            // A tap at the end of the grace period still has time for the app switch.
            long handoff = now + 3000L;
            if (session == s && s.detached && !s.ended && s.deadline < handoff) {
                s.deadline = handoff;
                main.removeCallbacks(s.expireMic);
                main.postDelayed(s.expireMic, Math.max(0L, handoff - SystemClock.elapsedRealtime()));
            }
        } else {
            s.hintOriginalField();
        }
    }

    static void serviceLost() {
        if (session != null) {
            session.requested = false;
            if (session.detached) session.endCapture();
        }
    }

    public static void candidate(DictatedText p, String text) {
        if (session != null && p == session.original) session.candidate = text;
    }
    public static CharSequence mark(DictatedText p, String text) {
        FocusGrace s = session;
        if (s == null || p != s.original || text.isEmpty()) return text;
        SpannableString value = new SpannableString(text);
        value.setSpan(new Annotation("gboard.asi.draft", s.marker), 0, value.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return value;
    }
    public static void written(DictatedText p, String raw, boolean complete) {
        FocusGrace s = session;
        if (s == null || p != s.original) return;
        String formatted = complete ? (raw.isEmpty() ? s.lastPreview : s.candidate) : p.preview;
        if (!formatted.isEmpty()) {
            s.delivered = true;
            if (s.window != null) s.window.wrote(formatted, complete);
            if (complete) s.lastCommitted = formatted;
        }
        s.lastPreview = p.preview;
    }

    /** Forward the IME action once, even if no dictation session exists. */
    public static boolean performAction(InputConnection input, int action) {
        FocusGrace previous = session;
        boolean accepted = input.performEditorAction(action);
        if (accepted && action == EditorInfo.IME_ACTION_SEND && previous != null) {
            Runnable stop = () -> {
                if (session == previous && !previous.ended && !previous.returning
                        && previous.original.editor == input) previous.afterSubmission();
            };
            if (Looper.myLooper() == Looper.getMainLooper()) stop.run();
            else main.post(stop);
        }
        return accepted;
    }

    private void afterSubmission() {
        // Late speech results must never enter the next message or the recovery buffer.
        submitted = true;
        owner.phrase = journal;  // end() calls keep(). This journal never edits the app.
        discard();
    }

    private boolean eligibleForReset() {
        return session == this && delivered && !ended && !returning && !foreignEditor
                && (!detached || SystemClock.elapsedRealtime() - detachedAt <= 1800);
    }

    private SubmittedDraft.State draftState() {
        EditorInfo info = owner.ime.getCurrentInputEditorInfo();
        if (info == null || origin.packageName == null || !origin.packageName.equals(info.packageName)
                || info.inputType != type || info.fieldId != field) return SubmittedDraft.State.UNKNOWN;
        InputConnection input = owner.ime.getCurrentInputConnection();
        if (input == null || (input != original.editor && (!chat || !detached)))
            return SubmittedDraft.State.UNKNOWN;
        return SubmittedDraft.read(input);
    }

    private boolean checkReset() {
        if (!eligibleForReset()) return false;
        EditorInfo info = owner.ime.getCurrentInputEditorInfo();
        if (detached && info != null && info.packageName != null
                && !info.packageName.equals(origin.packageName)) foreignEditor = true;
        if (foreignEditor || draftState() != SubmittedDraft.State.EMPTY) return false;
        afterSubmission();
        return true;
    }

    private boolean missingOrReplaced(SubmittedDraft.State state) {
        EditorInfo info = owner.ime.getCurrentInputEditorInfo();
        if (info != null && info.packageName != null && !info.packageName.equals(origin.packageName)) {
            foreignEditor = true;
            return false;
        }
        InputConnection current = owner.ime.getCurrentInputConnection();
        if (info == null || info.inputType == 0 || current == null)
            return !owner.ime.isInputViewShown();
        if (info.fieldId == field && info.inputType == type)
            return !owner.ime.isInputViewShown() && state == SubmittedDraft.State.UNKNOWN;
        // A chat may swap its composer for a differently identified empty text field.
        // Read only an ordinary message field in the origin app, never a popup app.
        return origin.packageName.equals(info.packageName) && SubmittedDraft.messageComposer(info)
                && SubmittedDraft.read(current) == SubmittedDraft.State.EMPTY;
    }

    private void checkMissingEditor() {
        if (!detached || !eligibleForReset()) return;
        SubmittedDraft.State state = draftState();
        if (state == SubmittedDraft.State.EMPTY) { afterSubmission(); return; }
        if (!chat || state == SubmittedDraft.State.HAS_TEXT || !missingOrReplaced(state)) return;
        int transition = detachGeneration;
        origin.ifStillFocused(() -> main.post(() -> {
            if (!eligibleForReset() || !detached || transition != detachGeneration) return;
            SubmittedDraft.State now = draftState();
            if (now == SubmittedDraft.State.EMPTY || missingOrReplaced(now)) afterSubmission();
        }));
    }

    public static void selectionChanged(InputMethodService ime, int start, int end) {
        FocusGrace s = session;
        if (s == null || s.owner.ime != ime || start != 0 || end != 0 || !s.eligibleForReset()) return;
        if (!s.checkReset()) {
            // Some editors deliver the selection callback one UI turn before the clear.
            main.removeCallbacks(s.resetCheck);
            main.postDelayed(s.resetCheck, 90L);
        }
    }

    public static boolean hidden(InputMethodService ime) {
        FocusGrace s = session;
        if (s == null || s.owner.ime != ime || s.ended || s.owner != AsiVoice.visible) return false;
        if (!unlocked(ime)) { s.discard(); return false; }
        if (s.detached) {
            EditorInfo info = ime.getCurrentInputEditorInfo();
            if (info != null && info.packageName != null && !info.packageName.equals(s.origin.packageName))
                s.foreignEditor = true;
            return true;
        }
        if (s.checkReset()) return false;
        if (s.owner.held || s.owner.stopping || s.owner.touch.press.pointer() >= 0
                || !s.requested || !DictationMicService.allowed(ime)) return false;
        s.origin.seal();
        s.detachedPreview = s.original.preview;
        s.journal.words.interrupted(s.detachedPreview);
        s.observeClearedDraft(s.owner);
        s.owner.phrase = s.journal;
        s.detached = true;
        s.detachedAt = SystemClock.elapsedRealtime();
        ++s.detachGeneration;
        if (s.delivered) {
            main.removeCallbacks(s.resetCheck);
            main.postDelayed(s.resetCheck, 140L);
            main.postDelayed(s.missingCheck, 550L);
        }
        s.returnRequested = false;
        s.deadline = SystemClock.elapsedRealtime() + GRACE_MS;
        main.postDelayed(s.expireMic, GRACE_MS);
        s.indicate();
        s.floatingMic.show(ime, s.number, s.owner.chip,
                s.detachedPreview.isEmpty() ? s.lastCommitted : s.detachedPreview);
        return true;
    }

    /** Called after validating the recognizer generation, before touching the current editor. */
    public static boolean buffering(AsiVoice v) {
        FocusGrace s = session;
        if (s == null || s.owner != v || s.ended) return false;
        if (!s.detached && v.editor != v.ime.getCurrentInputConnection()) hidden(v.ime);
        if (s.detached && !unlocked(v.ime)) { s.discard(); return false; }
        if (s.detached && SystemClock.elapsedRealtime() >= s.deadline) { s.endCapture(); return false; }
        return s.detached;
    }
    public static boolean skipSelection(InputMethodService ime) {
        FocusGrace s = session;
        if (s == null || s.owner.ime != ime || s.ended) return false;
        if (s.returning) return true;
        if (!buffering(s.owner)) return false;
        // Some messaging apps clear the composer in place without another onStartInputView.
        if (s.journal.words.needsResetCheck() && s.journal.words.hasRecovery()) {
            s.observeClearedDraft(s.owner);
            if (!s.journal.words.hasRecovery()) s.owner.graceRefresh();
        }
        return true;
    }

    public static void shown(AsiVoice v) {
        FocusGrace s = session;
        if (s == null || !s.detached) return;
        // Both onWindowShown and onStartInputView can fire. Verify against the *current* editor.
        main.post(() -> {
            if (session != s || !s.detached || v != AsiVoice.visible || !v.ime.isInputViewShown()) return;
            if (!unlocked(v.ime)) { s.discard(); return; }
            if (s.checkReset()) return;
            if (!v.graceEditable()) {
                EditorInfo info = v.ime.getCurrentInputEditorInfo();
                if (info != null && info.inputType != 0) s.discard();
                return;
            }
            if (!s.ended && SystemClock.elapsedRealtime() >= s.deadline) s.endCapture();
            if (session == s) {
                s.observeClearedDraft(v);
                if (s.matches(v, false)) s.restore(v);
            }
            if (AsiVoice.visible == v) v.graceRefresh();
        });
    }

    private void observeClearedDraft(AsiVoice v) {
        if (!detachedPreview.isEmpty() || lastCommitted.isEmpty() || !journal.words.needsResetCheck()) return;
        EditorInfo info = v.ime.getCurrentInputEditorInfo();
        InputConnection ic = v.ime.getCurrentInputConnection();
        if (ic == null || info == null || origin.packageName == null || !origin.packageName.equals(info.packageName)
                || field != info.fieldId || type != info.inputType) return;
        try {
            ExtractedTextRequest r = new ExtractedTextRequest();
            r.hintMaxChars = 64;
            ExtractedText t = ic.getExtractedText(r, 0);
            if (valid(t) && t.startOffset == 0 && t.selectionStart == 0
                    && t.selectionEnd == 0 && t.text.length() == 0) {
                journal.words.composerCleared(lastCommitted);
            }
        } catch (RuntimeException disconnected) { /* A disconnected editor cannot confirm a reset. */ }
    }

    private boolean matches(AsiVoice v, boolean confirmedByUser) {
        EditorInfo info = v.ime.getCurrentInputEditorInfo();
        InputConnection ic = v.ime.getCurrentInputConnection();
        if (ic == null || window == null || info == null || origin.packageName == null || !origin.packageName.equals(info.packageName)
                || field != info.fieldId || type != info.inputType) return false;
        try {
            ExtractedTextRequest r = new ExtractedTextRequest();
            r.hintMaxChars = 512;
            ExtractedText t = ic.getExtractedText(r, 0);
            if (!valid(t) || t.selectionStart != t.selectionEnd
                    || !window.matches(t.startOffset + t.selectionEnd, left(t, t.selectionEnd),
                                       right(t, t.selectionEnd))) return false;
            if (confirmedByUser || (ic == original.editor && info == originalInfo.get())) return true;
            // Messages can reuse a field ID in different conversations. A new connection needs
            // evidence attached to the actual original draft, even when two drafts read alike.
            CharSequence preceding = ic.getTextBeforeCursor(DraftWindow.SIZE, InputConnection.GET_TEXT_WITH_STYLES);
            if (preceding instanceof Spanned) {
                Spanned spans = (Spanned) preceding;
                for (Annotation tag : spans.getSpans(0, spans.length(), Annotation.class))
                    if ("gboard.asi.draft".equals(tag.getKey()) && marker.equals(tag.getValue())) return true;
            }
        } catch (RuntimeException disconnected) { return false; }
        return false;
    }

    private void restore(AsiVoice v) {
        if (returning) return;
        returning = true;
        InputConnection ic = v.ime.getCurrentInputConnection();
        original.editor = ic;
        try {
            boolean ok = journal.words.replay((text, complete) -> {
                if (v.ime.getCurrentInputConnection() != ic || !v.graceEditable()) return false;
                boolean wrote = complete ? original.finish(text) : original.partial(text);
                if (wrote) detachedPreview = original.preview;
                return wrote;
            }, ended);
            if (!ok) { endCapture(); return; }
            if (ended) { original.keep(); clear(); return; }
            owner.editor = ic;
            owner.phrase = original;
            detached = false;
            foreignEditor = false;
            main.removeCallbacks(resetCheck);
            main.removeCallbacks(missingCheck);
            main.removeCallbacks(returnHint);
            floatingMic.watch(v.chip);
            main.removeCallbacks(expireMic);
            indicate();
        } catch (RuntimeException disconnected) {
            endCapture();
        } finally {
            returning = false;
        }
    }

    private void hintOriginalField() {
        if (session != this || !detached || !returnRequested || ended || !unlocked(owner.ime)) return;
        android.widget.Toast.makeText(owner.ime,
                "Return to your original text field, or tap the ribbon or mic again to stop.",
                android.widget.Toast.LENGTH_SHORT).show();
    }

    private void indicate() {
        DictationMicService svc = DictationMicService.running;
        if (svc != null && requested && !ended) svc.update(number, detached);
    }

    private void endCapture() {
        if (session == this && !ended) owner.graceEnd();
    }
    public static void ending(AsiVoice v) {
        FocusGrace s = session;
        if (s == null || s.owner != v || s.ended) return;
        s.ended = true;
        main.removeCallbacks(s.resetCheck);
        main.removeCallbacks(s.missingCheck);
        main.removeCallbacks(s.returnHint);
        s.origin.seal();
        s.releaseDisplay();
        s.floatingMic.close();
        main.removeCallbacks(s.expireMic);
        if (DictationMicService.running != null) DictationMicService.running.remove();
        if (!s.submitted && s.detached && s.journal.words.hasRecovery()) main.postDelayed(s.expireText, RECOVERY_MS);
        else s.clear();
    }
    private void clear() {
        if (session != this) return;
        session = null;
        main.removeCallbacks(expireMic);
        main.removeCallbacks(expireText);
        if (registered) owner.ime.unregisterReceiver(screen);
        if (AsiVoice.visible != null) AsiVoice.visible.graceRefresh();
    }
    private void discard() {
        endCapture();
        clear();
    }
    public static void destroy(InputMethodService ime) {
        if (session != null && session.owner.ime == ime) session.discard();
        AsiVoice.hide(ime);
    }

    private static boolean showInsert(AsiVoice v) {
        FocusGrace s = session;
        return s != null && s.detached && s.journal.words.hasRecovery() && v.graceEditable() && unlocked(v.ime);
    }
    public static void decorate(AsiVoice v) {
        // refresh() has just written the recognizer's real status, before the recovery action below.
        if (session != null && session.owner == v && session.detached && !session.ended && !v.stopping)
            session.floatingMic.status(v.chip.getText());
        if (v.stopping && session != null && session.owner == v) session.releaseDisplay();
        if (showInsert(v)) {
            v.chip.setText("Insert buffered text");
            v.chip.setContentDescription("Insert buffered text");
            v.chip.setVisibility(View.VISIBLE);
        } else {
            v.chip.setContentDescription("Stop dictation");
            if (session != null && session.detached) v.chip.setVisibility(View.GONE);
        }
    }
    public static boolean tapChip(AsiVoice v) {
        FocusGrace s = session;
        if (!showInsert(v)) return false;
        s.observeClearedDraft(v);
        if (!showInsert(v)) {
            v.graceRefresh();
            return true;
        }
        s.endCapture();
        if (session != s) return true;
        if (s.matches(v, true)) { s.restore(v); return true; }
        InputConnection ic = v.ime.getCurrentInputConnection();
        DictatedText target = new DictatedText(ic, -1, -1);
        try {
            boolean inserted = s.journal.words.recover((words, undelivered, continuingPreview) -> {
                if (v.ime.getCurrentInputConnection() != ic || !v.graceEditable()) return false;
                String preview = s.detachedPreview.trim();
                boolean existingPrefix = false;
                if (continuingPreview && !preview.isEmpty() && words.startsWith(preview)) {
                    CharSequence left = ic.getTextBeforeCursor(preview.length(), 0);
                    existingPrefix = left != null && preview.contentEquals(left);
                }
                // Preserve mid-word revisions (e.g. "pack" -> "packing") and punctuation.
                String suffix = existingPrefix ? words.substring(preview.length()) : "";
                if (existingPrefix && !suffix.isEmpty() && !ic.finishComposingText()) return false;
                boolean wrote = existingPrefix ? suffix.isEmpty() || ic.commitText(suffix, 1)
                        : target.finish(undelivered);
                if (wrote) s.detachedPreview = "";
                return wrote;
            });
            if (inserted) s.clear();
        } catch (RuntimeException disconnected) { /* Preserve unconsumed words for another tap. */ }
        v.graceRefresh();
        return true;
    }
    public static boolean touch(MicTouch surface, MotionEvent e) {
        AsiVoice v = surface.voice;
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            lastDownTime = e.getEventTime();
            lastDownX = e.getRawX();
            lastDownY = e.getRawY();
            chipPress = null;
            if (!showInsert(v) || !hitChip(v, e)) return false;
            chipPress = v;
        }
        if (chipPress != v) return false;
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            chipPress = null;
            if (hitChip(v, e)) tapChip(v);
        } else if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) chipPress = null;
        return true;
    }
    private static boolean hitChip(AsiVoice v, MotionEvent e) {
        Rect area = new Rect();
        if (!v.chip.isShown() || !v.chip.getLocalVisibleRect(area)) return false;
        int[] xy = new int[2];
        v.chip.getLocationOnScreen(xy);
        return area.contains((int)e.getRawX() - xy[0], (int)e.getRawY() - xy[1]);
    }
}
