package com.FoodtimeNeo.notice;

import com.FoodtimeNeo.config.properties.NoticeRolloutProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;

/** Samples host/JVM pressure and computes adaptive batch size + delay for progressive rollout. */
@Component
public class ServerPerformanceSampler {
    public record Metrics(double cpuLoad, double memoryRatio, int activeConnections, String loadLevel) { }

    public record BatchPlan(int batchSize, long intervalMs, Metrics metrics) { }

    @FunctionalInterface
    public interface RawProbe {
        Metrics sample(int activeConnections);
    }

    private final NoticeRolloutProperties properties;
    private final RawProbe probe;

    @Autowired
    public ServerPerformanceSampler(NoticeRolloutProperties properties) {
        this(properties, null);
    }

    public ServerPerformanceSampler(NoticeRolloutProperties properties, RawProbe probe) {
        this.properties = properties == null ? NoticeRolloutProperties.defaults() : properties;
        this.probe = probe;
    }

    public Metrics sample(int activeConnections) {
        if (probe != null) {
            Metrics custom = probe.sample(activeConnections);
            return new Metrics(clamp(custom.cpuLoad()), clamp(custom.memoryRatio()),
                    Math.max(0, activeConnections), loadLevel(clamp(custom.cpuLoad()), clamp(custom.memoryRatio())));
        }
        double cpu = readCpuLoad();
        double mem = readMemoryRatio();
        return new Metrics(cpu, mem, Math.max(0, activeConnections), loadLevel(cpu, mem));
    }

    public BatchPlan plan(int activeConnections, Integer overrideBatchSize, Integer overrideIntervalMs) {
        Metrics metrics = sample(activeConnections);
        int batchSize = switch (metrics.loadLevel()) {
            case "HIGH" -> properties.minBatchSize();
            case "MEDIUM" -> properties.defaultBatchSize();
            default -> properties.maxBatchSize();
        };
        long intervalMs = switch (metrics.loadLevel()) {
            case "HIGH" -> properties.maxIntervalMs();
            case "MEDIUM" -> properties.defaultIntervalMs();
            default -> properties.minIntervalMs();
        };
        if (overrideBatchSize != null && overrideBatchSize > 0) {
            batchSize = Math.max(1, Math.min(1000, overrideBatchSize));
        }
        if (overrideIntervalMs != null && overrideIntervalMs >= 100) {
            intervalMs = Math.max(100L, Math.min(60_000L, overrideIntervalMs));
        }
        return new BatchPlan(batchSize, intervalMs, metrics);
    }

    private String loadLevel(double cpu, double mem) {
        if (cpu >= properties.highCpuThreshold() || mem >= properties.highMemoryThreshold()) {
            return "HIGH";
        }
        if (cpu >= properties.mediumCpuThreshold() || mem >= properties.mediumMemoryThreshold()) {
            return "MEDIUM";
        }
        return "LOW";
    }

    private static double readCpuLoad() {
        try {
            OperatingSystemMXBean bean = ManagementFactory.getOperatingSystemMXBean();
            if (bean instanceof com.sun.management.OperatingSystemMXBean sun) {
                double sys = sun.getCpuLoad();
                if (sys >= 0.0) return clamp(sys);
                double proc = sun.getProcessCpuLoad();
                if (proc >= 0.0) return clamp(proc);
            }
            double avg = bean.getSystemLoadAverage();
            int cpus = Math.max(1, bean.getAvailableProcessors());
            return avg >= 0.0 ? clamp(avg / cpus) : 0.1;
        } catch (RuntimeException ignored) {
            return 0.1;
        }
    }

    private static double readMemoryRatio() {
        Runtime rt = Runtime.getRuntime();
        long max = rt.maxMemory();
        if (max <= 0 || max == Long.MAX_VALUE) max = rt.totalMemory();
        if (max <= 0) return 0.1;
        long used = Math.max(0L, rt.totalMemory() - rt.freeMemory());
        return clamp((double) used / (double) max);
    }

    private static double clamp(double value) {
        if (!Double.isFinite(value)) return 0.0;
        return Math.max(0.0, Math.min(1.0, Math.round(value * 1000.0) / 1000.0));
    }
}
