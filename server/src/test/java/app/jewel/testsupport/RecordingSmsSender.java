package app.jewel.testsupport;

import app.jewel.signin.SmsSender;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Keeps the messages instead of sending them, and can be told to fail or hang once. */
public final class RecordingSmsSender implements SmsSender {

    private final Map<String, BlockingQueue<String>> unread = new ConcurrentHashMap<>();
    private final Map<String, Integer> counts = new ConcurrentHashMap<>();
    private final AtomicBoolean fail = new AtomicBoolean();
    private final AtomicReference<CountDownLatch> block = new AtomicReference<>();

    @Override
    public void sendOtp(String mobile, String otp) {
        counts.merge(mobile, 1, Integer::sum);
        if (fail.getAndSet(false)) {
            throw new IllegalStateException("provider refused " + mobile + " " + otp);
        }
        CountDownLatch latch = block.getAndSet(null);
        if (latch != null) {
            try {
                latch.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException("cut off", e);
            }
        }
        queue(mobile).add(otp);
    }

    /** The next OTP this number has not read yet. Sending happens after the answer, so this waits for it. */
    public String nextOtp(String mobile) {
        try {
            String otp = queue(mobile).poll(5, TimeUnit.SECONDS);
            if (otp == null) {
                throw new AssertionError("no SMS arrived");
            }
            return otp;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    public int count(String mobile) {
        return counts.getOrDefault(mobile, 0);
    }

    public void failNext() {
        fail.set(true);
    }

    /** The next message hangs until the returned latch is counted down. */
    public CountDownLatch blockNext() {
        CountDownLatch latch = new CountDownLatch(1);
        block.set(latch);
        return latch;
    }

    private BlockingQueue<String> queue(String mobile) {
        return unread.computeIfAbsent(mobile, m -> new LinkedBlockingQueue<>());
    }
}
