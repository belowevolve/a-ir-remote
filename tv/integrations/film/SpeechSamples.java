package mov.film;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Sample both halves even when the network runs out of time. */
final class SpeechSamples {
    private static final int[] ORDER = {2, 5, 0, 7, 3, 4, 1, 6};
    private final AtomicInteger next = new AtomicInteger();
    private final List<SubsSpeech.Window> samples = new ArrayList<>();
    private boolean closed;

    List<SubsSpeech.Window> read(Context context, Align.Side source, long duration,
                                 Align.Job job, Speech.Progress progress) throws InterruptedException {
        String audio = Speech.audioOnly(source.url);
        int workers = audio.equals(source.url) ? 1 : 3;
        CountDownLatch finished = new CountDownLatch(workers);
        for (int i = 0; i < workers; i++) {
            new Thread(() -> {
                try {
                    Align.Side side = new Align.Side(audio, source.headers, source.ua);
                    side.slow = source.slow;
                    collect(context, side, duration, job, progress);
                } catch (Exception failure) {
                    if (!job.isCancelled()) Diag.e("Speech sample", failure);
                } finally {
                    finished.countDown();
                }
            }, "speech-sample").start();
        }
        if (!finished.await(13_700, TimeUnit.MILLISECONDS)) job.cancel();
        synchronized (samples) {
            closed = true;
            return new ArrayList<>(samples);
        }
    }

    private void collect(Context context, Align.Side side, long duration, Align.Job job, Speech.Progress progress) throws java.io.IOException {
        Align.Clip clip = Align.Clip.open(context, side, "speech", job);
        if (clip == null) return;
        try (Vad vad = Vad.open(3)) {
            if (vad == null) return;
            for (int i; (i = next.getAndIncrement()) < ORDER.length && !job.isCancelled(); ) {
                long start = Speech.start(ORDER[i], duration);
                try (Ten ten = Ten.open()) {
                    boolean[] speech = clip.segments != null
                        ? Speech.fromHls(context, clip, start, vad, ten, job)
                        : Speech.fromFile(context, side, start, vad, ten, job);
                    synchronized (samples) {
                        if (closed) return;
                        if (speech != null) {
                            samples.add(new SubsSpeech.Window((int) start, speech));
                            progress.at(samples.size(), ORDER.length);
                        }
                    }
                }
            }
        } finally {
            clip.close();
        }
    }
}
