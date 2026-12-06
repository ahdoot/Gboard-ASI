package local.gboard.asi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

public class StreamingTest {
    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void samples(boolean shortReads) {
        StreamingReads reader = new StreamingReads();
        Random random = new Random(23419);
        int time = 0, calls = 0;
        for (int i = 0; i < 5000; ++i) {
            int size = reader.nextSize();
            check(size > 0 && size <= (time < 10240 ? 160 : 640));
            int n = shortReads ? 1 + random.nextInt(size) : size;
            int end = time + n;
            if (time >= 10240) {
                int wait = (2368 - time % 2560 + 2560) % 2560;
                check(end <= time + (wait == 0 ? 2560 : wait));
                if (!shortReads) {
                    calls++;
                    if (end % 5120 == 0) { check(calls == 9); calls = 0; }
                }
            }
            check(reader.recorded(n) == (time / 5120 < end / 5120));
            time = end;
        }
    }

    static Runnable event(List<String> seen, String text) {
        return () -> seen.add(text);
    }

    private static void delivery() {
        LivePreviews live = new LivePreviews();
        List<String> seen = new ArrayList<>();
        List<Runnable> queue = new ArrayList<>();
        for (String s : Arrays.asList("a", "ab", "abc", "abcd"))
            queue.add(live.delivery(event(seen, s), false));
        queue.forEach(Runnable::run);
        check(seen.equals(Arrays.asList("a", "abcd")));
        seen.clear(); queue.clear();
        queue.add(live.delivery(event(seen, "abcde"), false));
        queue.add(event(seen, "focus change"));
        queue.add(live.delivery(event(seen, "abcdef"), false));
        queue.add(live.delivery(event(seen, "abcdef."), true));
        queue.add(live.delivery(event(seen, "Second"), false));
        queue.add(live.delivery(event(seen, "Second phrase"), false));
        live.newPhrase(); // reset with no final emission
        queue.add(live.delivery(event(seen, "Third"), false));
        queue.add(live.delivery(event(seen, "Third phrase."), true));
        queue.forEach(Runnable::run);
        check(seen.equals(Arrays.asList("focus change", "abcdef.", "Second",
                                       "Second phrase", "Third", "Third phrase.")));
        seen.clear();
        for (String s : Arrays.asList("I", "I am", "I am speaking"))
            live.delivery(event(seen, s), false).run();
        live.delivery(event(seen, "I am speaking."), true).run();
        check(seen.equals(Arrays.asList("I", "I am", "I am speaking", "I am speaking.")));
    }

    public static void main(String[] args) {
        samples(false);
        samples(true);
        delivery();
        System.out.println("PASS normal and short reads, decoder boundaries, route checks, preview ordering and final delivery");
    }
}
