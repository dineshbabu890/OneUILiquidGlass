package io.github.igorcv88.oneuiliquidglass.ui;

import io.github.igorcv88.oneuiliquidglass.MainActivity;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * MainActivity starts a real getprop read on its single-thread io executor, which fails off a
 * device and marks the property reader unavailable. A test that then sets its own read must wait
 * for that read first, or the read can land after it and leave the plan empty (seen on CI only,
 * run 47824906210).
 */
final class ActivityIo {
    private ActivityIo() {}

    static void drain(MainActivity a) {
        try {
            java.lang.reflect.Field f = MainActivity.class.getDeclaredField("io");
            f.setAccessible(true);
            ((ExecutorService) f.get(a)).submit(() -> { }).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
