package org.agrona;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static java.nio.file.StandardOpenOption.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IoUtilVirtualThreadPerfTest {

    @TempDir
    Path tempDir;

    private static int filesCount() {
        // default: 2 × CPU cores, or override with -DioUtil.test.files=...
        int def = Math.max(2, Runtime.getRuntime().availableProcessors() * 30);
        return Integer.getInteger("ioUtil.test.files", def);
    }

    private static long lengthBytes() {
        // default: 16 MiB per file, override with -DioUtil.test.length.mb=...
        long mb = Long.getLong("ioUtil.test.length.mb", 16L);
        return mb * 1024L * 1024L;
    }

    @SuppressWarnings("try")
    @Test
    void sequentialCreation_logsDuration_andVerifiesSize() throws Exception {
        final int N = filesCount();
        final long len = lengthBytes();

        long startNs = System.nanoTime();
        for (int i = 0; i < N; i++) {
            Path p = tempDir.resolve("seq-" + i + ".bin");
            // create + zero-fill synchronously (createEmptyFile joins fill)
            try (FileChannel ch = IoUtil.createEmptyFile(p.toFile(), len, true)) {
                // channel closed by try-with-resources
            }
            assertTrue(Files.exists(p));
            assertEquals(len, Files.size(p));
        }
        long durNs = System.nanoTime() - startNs;
        System.out.printf("Sequential: created %d files × %d MiB in %.3f s%n",
                N, (len / (1024 * 1024)), durNs / 1e9);
    }

    @SuppressWarnings("try")
    @Test
    void virtualThreadsCreation_logsDuration_andVerifiesTotalSize() throws Exception {
        final int N = filesCount();
        final long len = lengthBytes();
        final List<Future<?>> futures = new ArrayList<>(N);

        long startNs = System.nanoTime();
        try (var vt = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < N; i++) {
                final Path p = tempDir.resolve("vt-" + i + ".bin");
                futures.add(vt.submit(() -> {
                    try (FileChannel ch = IoUtil.createEmptyFile(p.toFile(), len, true)) {
                        // channel closed
                    }
                    return null;
                }));
            }
            // wait for all
            for (Future<?> f : futures) f.get();
        }
        long durNs = System.nanoTime() - startNs;

        long total = 0;
        for (int i = 0; i < N; i++) {
            Path p = tempDir.resolve("vt-" + i + ".bin");
            assertTrue(Files.exists(p));
            total += Files.size(p);
        }
        assertEquals(N * len, total);

        System.out.printf("Virtual threads: created %d files × %d MiB in %.3f s%n",
                N, (len / (1024 * 1024)), durNs / 1e9);
    }

    @SuppressWarnings("try")
    @Test
    void manySmallFiles_virtualThreads_logsDuration() throws Exception {
        final int N = Integer.getInteger("ioUtil.test.small.files", 100); // override with -DioUtil.test.small.files=...
        final long len = Long.getLong("ioUtil.test.small.length.kb", 1024L) * 1024L; // default 1 MiB

        long startNs = System.nanoTime();
        try (var vt = Executors.newVirtualThreadPerTaskExecutor()) {
            final List<Future<?>> futures = new ArrayList<>(N);
            for (int i = 0; i < N; i++) {
                final Path p = tempDir.resolve("vt-small-" + i + ".bin");
                futures.add(vt.submit(() -> {
                    try (FileChannel ch = IoUtil.createEmptyFile(p.toFile(), len, true)) {}
                    return null;
                }));
            }
            for (Future<?> f : futures) f.get();
        }
        long durNs = System.nanoTime() - startNs;

        // sanity check a few files (not all, to keep it quick)
        for (int i = 0; i < Math.min(N, 5); i++) {
            Path p = tempDir.resolve("vt-small-" + i + ".bin");
            assertTrue(Files.exists(p));
            assertEquals(len, Files.size(p));
        }

        System.out.printf("Virtual threads (small files): created %d files × %d KiB in %.3f s%n",
                N, (len / 1024), durNs / 1e9);
    }
}
