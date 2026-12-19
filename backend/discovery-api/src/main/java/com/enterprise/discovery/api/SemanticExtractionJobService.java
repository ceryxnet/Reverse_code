package com.enterprise.discovery.api;

import com.enterprise.discovery.parser.java.semantic.SemanticExtractionConfig;
import com.enterprise.discovery.parser.java.semantic.SemanticExtractionScope;
import com.enterprise.discovery.parser.java.semantic.SemanticExtractionSummary;
import com.enterprise.discovery.parser.java.semantic.SemanticTriageAndCache;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class SemanticExtractionJobService {
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            runnable -> {
                Thread thread = new Thread(runnable, "semantic-ai-job");
                thread.setDaemon(true);
                return thread;
            });
    private final AtomicReference<Job> current = new AtomicReference<>();

    public Map<String, Object> start(
            Path repository, Path outputDirectory, String aiNodeUrl,
            String provider, String modelName,
            SemanticExtractionScope scope) {
        return start(repository, outputDirectory, aiNodeUrl, provider, modelName, "",
                scope);
    }

    public Map<String, Object> start(
            Path repository, Path outputDirectory, String aiNodeUrl,
            String provider, String modelName, String apiKey,
            SemanticExtractionScope scope) {
        Job active = current.get();
        if (active != null && active.isRunning()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Semantic AI extraction job " + active.id + " is already running");
        }
        Job job = new Job(UUID.randomUUID().toString());
        current.set(job);
        job.future = executor.submit(() -> {
            job.state.set(JobState.RUNNING);
            job.startedAt.set(Instant.now().toString());
            try {
                SemanticExtractionSummary summary = new SemanticTriageAndCache(
                        SemanticExtractionConfig.defaults(
                                aiNodeUrl, provider, modelName, apiKey))
                        .extract(repository, outputDirectory, scope,
                                job.cancelRequested, job.total::set,
                                job.processed::set);
                if (job.cancelRequested.get()) {
                    job.state.set(JobState.CANCELLED);
                } else {
                    job.state.set(JobState.COMPLETED);
                    job.summary.set(summary);
                }
            } catch (Exception exception) {
                if (job.cancelRequested.get() || Thread.currentThread().isInterrupted()) {
                    job.state.set(JobState.CANCELLED);
                } else {
                    job.state.set(JobState.FAILED);
                    job.error.set(exception.getMessage() == null
                            ? exception.getClass().getSimpleName()
                            : exception.getMessage());
                }
            } finally {
                job.finishedAt.set(Instant.now().toString());
            }
        });
        return job.view();
    }

    public Map<String, Object> get(String id) {
        Job job = current.get();
        if (job == null || !job.id.equals(id)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Semantic AI job not found: " + id);
        }
        return job.view();
    }

    public Map<String, Object> current() {
        Job job = current.get();
        return job == null ? Map.of("active", false) : job.view();
    }

    public Map<String, Object> cancel(String id) {
        Job job = current.get();
        if (job == null || !job.id.equals(id)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Semantic AI job not found: " + id);
        }
        if (!job.isRunning()) return job.view();
        job.cancelRequested.set(true);
        if (job.future != null) job.future.cancel(true);
        job.state.set(JobState.CANCELLING);
        return job.view();
    }

    private enum JobState {
        QUEUED, RUNNING, CANCELLING, COMPLETED, FAILED, CANCELLED
    }

    private static final class Job {
        private final String id;
        private final AtomicReference<JobState> state =
                new AtomicReference<>(JobState.QUEUED);
        private final AtomicBoolean cancelRequested = new AtomicBoolean();
        private final AtomicLong processed = new AtomicLong();
        private final AtomicLong total = new AtomicLong();
        private final AtomicReference<String> startedAt = new AtomicReference<>();
        private final AtomicReference<String> finishedAt = new AtomicReference<>();
        private final AtomicReference<String> error = new AtomicReference<>();
        private final AtomicReference<SemanticExtractionSummary> summary =
                new AtomicReference<>();
        private volatile Future<?> future;

        private Job(String id) {
            this.id = id;
        }

        private boolean isRunning() {
            JobState value = state.get();
            return value == JobState.QUEUED
                    || value == JobState.RUNNING
                    || value == JobState.CANCELLING;
        }

        private Map<String, Object> view() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("active", isRunning());
            result.put("id", id);
            result.put("state", state.get().name());
            result.put("processed", processed.get());
            result.put("total", total.get());
            long totalValue = total.get();
            result.put("progressPercent", totalValue <= 0
                    ? 0
                    : Math.min(100, (processed.get() * 100) / totalValue));
            result.put("cancelRequested", cancelRequested.get());
            result.put("startedAt", startedAt.get());
            result.put("finishedAt", finishedAt.get());
            result.put("error", error.get());
            result.put("summary", summary.get());
            return result;
        }
    }
}
