package org.bbnors.runelite;

import org.bbnors.api.model.ClientUnavailableException;
import org.junit.Test;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Phase 4.1: a client-thread read either answers or says why it cannot. A legitimate false /
 * empty / null answer is OK; a timeout, a failure or a closed bridge is never turned into one.
 * No RuneLite client needed.
 */
public class ClientThreadBridgeTest {

    /** A real single-thread "client thread". */
    private static final class Loop implements AutoCloseable {
        final ExecutorService exec = Executors.newSingleThreadExecutor();
        final AtomicReference<Thread> thread = new AtomicReference<>();

        Loop() throws Exception {
            exec.submit(() -> thread.set(Thread.currentThread())).get();
        }

        ClientThreadBridge bridge(long timeoutMs) {
            return new ClientThreadBridge(() -> Thread.currentThread() == thread.get(), exec::execute, timeoutMs);
        }

        @Override
        public void close() {
            exec.shutdownNow();
        }
    }

    @Test
    public void successfulReadRunsOnTheClientThread() throws Exception {
        try (Loop loop = new Loop()) {
            ClientThreadBridge b = loop.bridge(1000);
            BridgeRead<Thread> r = b.read(Thread::currentThread);
            assertTrue(r.toString(), r.ok());
            assertSame(loop.thread.get(), r.orThrow());
            assertEquals(1, b.okReads());
            assertTrue(b.stats(), b.stats().startsWith("reads ok 1, timeout 0, failed 0, unavailable 0"));
        }
    }

    @Test
    public void legitimateFalseEmptyAndNullAnswersAreAnswers() throws Exception {
        try (Loop loop = new Loop()) {
            ClientThreadBridge b = loop.bridge(1000);
            assertEquals(Boolean.FALSE, b.call(() -> false));
            assertEquals(List.of(), b.call(List::of));
            assertNull("null (e.g. 'not visible') is a real answer", b.call(() -> null));
            assertEquals(java.util.Optional.empty(), b.call(java.util.Optional::empty));
            assertEquals(4, b.okReads());
            assertEquals(0, b.timeouts() + b.failures() + b.unavailableReads());
        }
    }

    @Test
    public void aStuckClientThreadIsATimeoutNotAnAnswer() throws Exception {
        try (Loop loop = new Loop()) {
            ClientThreadBridge b = loop.bridge(200);
            loop.exec.execute(() -> {
                try {
                    Thread.sleep(1_000);   // frozen / loading
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            long t0 = System.nanoTime();
            BridgeRead<Boolean> r = b.read(() -> false);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            assertEquals(BridgeRead.Status.TIMEOUT, r.status());
            assertFalse(r.ok());
            assertTrue("gives up near the timeout, not later: " + ms, ms >= 150 && ms < 900);
            try {
                r.orThrow();
                fail("a timeout must not become false");
            } catch (ClientUnavailableException e) {
                assertEquals(ClientUnavailableException.Kind.TIMEOUT, e.kind());
                assertTrue(e.getMessage(), e.getMessage().contains("did not answer within 200 ms"));
            }
            assertEquals(1, b.timeouts());
            assertTrue(b.stats(), b.stats().contains("last problem: client thread did not answer within 200 ms"));
        }
    }

    @Test
    public void aLateAnswerAfterTheTimeoutIsDropped() throws Exception {
        try (Loop loop = new Loop()) {
            ClientThreadBridge b = loop.bridge(100);
            loop.exec.execute(() -> {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            AtomicInteger ran = new AtomicInteger();
            assertEquals(BridgeRead.Status.TIMEOUT, b.read(ran::incrementAndGet).status());
            loop.exec.submit(() -> { }).get(2, TimeUnit.SECONDS);   // let the queue drain
            assertEquals("the queued read was cancelled, not run late", 0, ran.get());
        }
    }

    @Test
    public void aReadThatThrowsIsAFailureWithItsCause() throws Exception {
        try (Loop loop = new Loop()) {
            ClientThreadBridge b = loop.bridge(1000);
            IllegalStateException boom = new IllegalStateException("widget gone");
            BridgeRead<Object> r = b.read(() -> {
                throw boom;
            });
            assertEquals(BridgeRead.Status.FAILED, r.status());
            try {
                r.orThrow();
                fail();
            } catch (ClientUnavailableException e) {
                assertEquals(ClientUnavailableException.Kind.FAILED, e.kind());
                assertSame(boom, e.getCause());
            }
            assertEquals(1, b.failures());
        }
    }

    @Test
    public void aClosedBridgeIsUnavailableWithoutTouchingTheClient() {
        AtomicInteger queued = new AtomicInteger();
        ClientThreadBridge b = new ClientThreadBridge(() -> false, r -> queued.incrementAndGet(), 1000);
        b.close();
        long t0 = System.nanoTime();
        BridgeRead<Boolean> r = b.read(() -> true);
        assertEquals(BridgeRead.Status.UNAVAILABLE, r.status());
        assertTrue("immediate, no waiting", (System.nanoTime() - t0) / 1_000_000 < 100);
        assertEquals(0, queued.get());
        try {
            b.call(() -> true);
            fail();
        } catch (ClientUnavailableException e) {
            assertEquals(ClientUnavailableException.Kind.UNAVAILABLE, e.kind());
        }
        assertEquals(2, b.unavailableReads());
    }

    @Test
    public void closingFailsWaitingReadsAtOnceAndTheirWorkNeverRuns() throws Exception {
        java.util.List<Runnable> queued = new java.util.concurrent.CopyOnWriteArrayList<>();
        ClientThreadBridge b = new ClientThreadBridge(() -> false, queued::add, 5_000);
        AtomicInteger ran = new AtomicInteger();
        java.util.concurrent.CompletableFuture<BridgeRead<Integer>> waiting =
                java.util.concurrent.CompletableFuture.supplyAsync(() -> b.read(ran::incrementAndGet));
        while (queued.isEmpty()) Thread.onSpinWait();   // the read is queued and its caller is waiting
        long t0 = System.nanoTime();
        b.close();
        BridgeRead<Integer> r = waiting.get(2, TimeUnit.SECONDS);
        assertEquals(r.toString(), BridgeRead.Status.UNAVAILABLE, r.status());
        assertTrue("returned at close, not after the 5 s timeout", (System.nanoTime() - t0) / 1_000_000 < 1_000);
        queued.forEach(Runnable::run);   // the client thread gets to the queued work later
        assertEquals("work queued before shutdown is not run after it", 0, ran.get());
    }

    @Test
    public void aClientThreadThatRejectsWorkIsUnavailable() {
        ClientThreadBridge b = new ClientThreadBridge(() -> false, r -> {
            throw new RejectedExecutionException("shutting down");
        }, 1000);
        BridgeRead<Boolean> r = b.read(() -> true);
        assertEquals(BridgeRead.Status.UNAVAILABLE, r.status());
        assertTrue(r.problem(), r.problem().contains("shutting down"));
    }

    @Test
    public void onTheClientThreadReadsRunInlineAndFailuresAreStillReported() {
        AtomicInteger queued = new AtomicInteger();
        ClientThreadBridge b = new ClientThreadBridge(() -> true, r -> queued.incrementAndGet(), 1000);
        assertEquals("inline", b.call(() -> "inline"));
        assertEquals("never queued (no deadlock)", 0, queued.get());
        assertEquals(BridgeRead.Status.FAILED, b.read(() -> {
            throw new IllegalStateException("x");
        }).status());
    }

    @Test
    public void diagnosticTextMayDescribeAMissingAnswer() {
        ClientThreadBridge b = new ClientThreadBridge(() -> false, r -> { }, 50);
        BridgeRead<String> r = b.read(() -> "report");
        assertEquals("unavailable", r.orDescribe("unavailable"));
        assertEquals(BridgeRead.Status.TIMEOUT, r.status());
    }
}
