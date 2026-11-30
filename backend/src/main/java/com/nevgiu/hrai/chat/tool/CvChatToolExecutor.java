package com.nevgiu.hrai.chat.tool;

import com.nevgiu.hrai.chat.CvChatException;
import com.nevgiu.hrai.chat.CvChatStageTimers;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Runs read tools on virtual threads so the caller can stop waiting after a reviewed timeout without occupying a
 * platform thread. This singleton owns only the executor; tenant, authentication, and call-count state remain in
 * request-scoped collaborators.
 */
@Component
class CvChatToolExecutor {
    // Hikari's default pool has ten connections. Keep tool work at or below that conservative baseline so an
    // unbounded virtual-thread executor cannot create an equally unbounded wave of repository/provider calls. The
    // later concurrency benchmark may tune this reviewed application limit against measured downstream capacity.
    private static final int DEFAULT_MAX_CONCURRENT_EXECUTIONS = 10;
    private static final Duration DEFAULT_CAPACITY_WAIT = Duration.ofMillis(100);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Duration timeout;
    private final Semaphore concurrencyPermits;
    private final Duration capacityWait;
    private final CvChatStageTimers stageTimers;

    @Autowired
    CvChatToolExecutor(CvChatStageTimers stageTimers) {
        this(Duration.ofSeconds(3), DEFAULT_MAX_CONCURRENT_EXECUTIONS, DEFAULT_CAPACITY_WAIT, stageTimers);
    }

    CvChatToolExecutor(Duration timeout, CvChatStageTimers stageTimers) {
        this(timeout, DEFAULT_MAX_CONCURRENT_EXECUTIONS, DEFAULT_CAPACITY_WAIT, stageTimers);
    }

    CvChatToolExecutor(Duration timeout, int maxConcurrentExecutions, Duration capacityWait,
                       CvChatStageTimers stageTimers) {
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("Tool timeout must be positive");
        }
        if (maxConcurrentExecutions < 1) {
            throw new IllegalArgumentException("Maximum concurrent tool executions must be positive");
        }
        if (capacityWait == null || capacityWait.isNegative() || capacityWait.isZero()) {
            throw new IllegalArgumentException("Tool capacity wait must be positive");
        }
        this.timeout = timeout;
        // Fair acquisition prevents a sustained stream of newer requests from repeatedly overtaking an older waiter.
        this.concurrencyPermits = new Semaphore(maxConcurrentExecutions, true);
        this.capacityWait = capacityWait;
        this.stageTimers = stageTimers;
    }

    <T> T execute(Supplier<T> action) {
        return execute(action, timeout);
    }

    /**
     * The caller is the thread handling the chat request. It submits the task and waits with
     * {@code Future.get(timeout)}, so its timeout includes both permit waiting and tool execution.
     * The worker is the virtual thread that acquires the permit and runs the tool action.
     *
     * <p>If the caller times out, cancellation requests an interrupt; it does not guarantee that the
     * worker has stopped. For example, a database read may continue after the caller returns a timeout.
     * The worker keeps its permit until the action exits, and the execution timer measures that actual
     * duration rather than the caller's wait or HTTP outcome.</p>
     */
    <T> T execute(Supplier<T> action, Duration operationTimeout) {
        // Future.get provides a hard upper bound for the tool caller. Cancellation interrupts the virtual thread on a
        // best-effort basis; repository/driver code must still honor interruption for the underlying work to stop.
        Future<T> future = executor.submit(() -> executeWithinConcurrencyLimit(action));
        try {
            return future.get(operationTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException failure) {
            future.cancel(true);
            throw new CvChatException(HttpStatus.GATEWAY_TIMEOUT, "CV chat tool execution timed out");
        } catch (InterruptedException failure) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new CvChatException(HttpStatus.SERVICE_UNAVAILABLE, "CV chat tool execution interrupted");
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof RuntimeException runtimeFailure) {
                throw runtimeFailure;
            }
            throw new CvChatException(HttpStatus.BAD_GATEWAY, "CV chat tool execution failed");
        }
    }

    private <T> T executeWithinConcurrencyLimit(Supplier<T> action) {
        stageTimers.measure(CvChatStageTimers.Stage.TOOL_PERMIT_WAIT, this::acquirePermit);
        try {
            // Time actual downstream work, which can outlive the caller if it ignores cancellation.
            return stageTimers.measure(CvChatStageTimers.Stage.TOOL_EXECUTION, action);
        } finally {
            // Release only after the action exits, even if the caller has already timed out.
            concurrencyPermits.release();
        }
    }

    private boolean acquirePermit() {
        try {
            // Waiting stays on the virtual thread and is included in the caller's reviewed timeout.
            if (!concurrencyPermits.tryAcquire(capacityWait.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new CvChatException(HttpStatus.SERVICE_UNAVAILABLE,
                        "CV chat tool execution capacity is unavailable");
            }
            return true;
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new CvChatException(HttpStatus.SERVICE_UNAVAILABLE, "CV chat tool execution interrupted");
        }
    }

    @PreDestroy
    void shutdown() {
        // Do not leave virtual-thread tasks alive while Spring is stopping or replacing the application context.
        executor.shutdownNow();
    }
}
