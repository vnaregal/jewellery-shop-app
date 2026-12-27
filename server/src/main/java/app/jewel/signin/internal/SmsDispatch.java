package app.jewel.signin.internal;

import app.jewel.shared.tenant.PlainTx;
import app.jewel.signin.SmsSender;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Sends SMS after the answer has gone, on its own few threads, so a slow provider holds nobody up. */
@Component
public class SmsDispatch implements DisposableBean {

    private static final Logger LOG = LoggerFactory.getLogger(SmsDispatch.class);
    private static final int THREADS = 4;
    private static final int WAITING = 100;
    private static final int CUT_OFF_SECONDS = 10;

    private final SmsSender sender;
    private final PlainTx plainTx;
    private final OtpRequests otps;
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(THREADS, THREADS, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(WAITING), Thread.ofPlatform().daemon().name("sms-", 0).factory());
    private final ScheduledExecutorService cutOff =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("sms-cut-off").factory());

    SmsDispatch(ObjectProvider<SmsSender> sender, PlainTx plainTx, OtpRequests otps) {
        this.sender = sender.getIfAvailable(() -> {
            throw new IllegalStateException("No SMS sender. Only the dev profile has a built-in one.");
        });
        this.plainTx = plainTx;
        this.otps = otps;
    }

    public void send(UUID requestId, String mobile, String otp) {
        try {
            pool.execute(() -> finish(requestId, trySend(requestId, mobile, otp)));
        } catch (RejectedExecutionException e) {
            LOG.warn("SMS for request {} not sent: too many are waiting", requestId);
            finish(requestId, false);
        }
    }

    private boolean trySend(UUID requestId, String mobile, String otp) {
        Thread sending = Thread.currentThread();
        ScheduledFuture<?> timer = cutOff.schedule(sending::interrupt, CUT_OFF_SECONDS, TimeUnit.SECONDS);
        try {
            sender.sendOtp(mobile, otp);
            return true;
        } catch (RuntimeException e) {
            // Only the type: a provider's message may repeat the number or the code.
            LOG.warn("SMS for request {} failed: {}", requestId, e.getClass().getName());
            return false;
        } finally {
            timer.cancel(false);
            Thread.interrupted(); // a late cut-off must not disturb the next message or the database
        }
    }

    private void finish(UUID requestId, boolean sent) {
        try {
            plainTx.run(c -> {
                otps.smsStatus(c, requestId, sent);
                return null;
            });
        } catch (RuntimeException e) {
            LOG.warn("SMS status of request {} not saved", requestId, e);
        }
    }

    @Override
    public void destroy() throws InterruptedException {
        pool.shutdown();
        pool.awaitTermination(CUT_OFF_SECONDS, TimeUnit.SECONDS);
        pool.shutdownNow();
        cutOff.shutdownNow();
    }
}
