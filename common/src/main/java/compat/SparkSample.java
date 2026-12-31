package github.micheanl.mcgltf.compat;

import github.micheanl.mcgltf.Integrations;
import github.micheanl.mcgltf.ModelRenderer;
import java.util.Optional;
import java.util.OptionalDouble;
import me.lucko.spark.api.Spark;
import me.lucko.spark.api.SparkProvider;
import me.lucko.spark.api.statistic.StatisticWindow;

public record SparkSample(ModelRenderer.Statistics renderer, double processCpu, double systemCpu,
                          OptionalDouble meanTickMillis, OptionalDouble p95TickMillis,
                          long collections, long collectionMillis) {
    public static Optional<SparkSample> capture(ModelRenderer renderer) {
        return Integrations.sparkAvailable() ? Provider.capture(renderer) : Optional.empty();
    }

    // Resolve the optional API only when its provider is installed.
    private static final class Provider {
        static Optional<SparkSample> capture(ModelRenderer renderer) {
            Spark spark;
            try {
                spark = SparkProvider.get();
            } catch (IllegalStateException unavailable) {
                return Optional.empty();
            }
            var cpu = StatisticWindow.CpuUsage.SECONDS_10;
            var ticks = spark.mspt();
            var times = ticks == null ? null : ticks.poll(StatisticWindow.MillisPerTick.SECONDS_10);
            long collections = 0;
            long millis = 0;
            for (var collector : spark.gc().values()) {
                collections += collector.totalCollections();
                millis += collector.totalTime();
            }
            return Optional.of(new SparkSample(renderer.statistics(), spark.cpuProcess().poll(cpu),
                    spark.cpuSystem().poll(cpu), times == null ? OptionalDouble.empty() : OptionalDouble.of(times.mean()),
                    times == null ? OptionalDouble.empty() : OptionalDouble.of(times.percentile95th()), collections, millis));
        }
    }
}
