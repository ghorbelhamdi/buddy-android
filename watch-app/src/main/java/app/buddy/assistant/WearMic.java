package app.buddy.assistant;

import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Process;
import android.os.SystemClock;

/**
 * The watch's microphone. One thread reads it and hands the sound to the connection, whose own thread sends it, so a slow
 * moment of Bluetooth loses nothing.
 *
 * Some watches keep the sound chip off that their microphone hangs on, and Android then records nothing but zeros. Where
 * the chip can be asked, it is switched on first. Silence is never sent in place of words: the zeros at the start are left
 * out, and when nothing else comes the recording ends and says so.
 */
final class WearMic extends Thread {
    enum End { DONE, FULL, SILENT, FAILED }

    /** On the main thread. */
    interface Ear {
        /** The first sound is here: from now on it listens. */
        void open();

        /** The recording is over, and so many bytes were sent. Not called after cancel(). */
        void over(End why, int bytes);
    }

    private static final int ZEROS_MS = 1000, WAKE_MS = 2500;

    /** How loud the last moment was, from 0 to 1. */
    volatile float level;
    private volatile boolean stop, dropped;
    private final WearLink link;
    private final Ear ear;

    WearMic(WearLink link, Ear ear) {
        super("buddy-mic");
        this.link = link;
        this.ear = ear;
    }

    static boolean has(Context c) {
        return c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_MICROPHONE);
    }

    /** The user is done: what was said until now counts. */
    void done() {
        stop = true;
    }

    /** Nothing of it counts. */
    void cancel() {
        dropped = true;
        stop = true;
    }

    @Override
    public void run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        int bytes = 0;
        End end = End.FAILED;
        AudioRecord mic = null;
        try {
            boolean woken = wake();
            int least = AudioRecord.getMinBufferSize(WatchWire.AUDIO_HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, WatchWire.AUDIO_HZ, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(2 * least, WatchWire.AUDIO_HZ * 2)); // (a second, for a slow moment)
            if (mic.getState() != AudioRecord.STATE_INITIALIZED) return;
            mic.startRecording();
            long patience = SystemClock.elapsedRealtime() + (woken ? WAKE_MS : ZEROS_MS);
            boolean open = false;
            byte[] frame = new byte[WatchWire.AUDIO_FRAME];
            int have = 0;
            while (!stop) {
                int n = mic.read(frame, have, frame.length - have);
                if (n <= 0) return;
                have += n;
                if (have < frame.length) continue;
                have = 0;
                int peak = peak(frame);
                if (!open) {
                    if (peak == 0) {
                        if (SystemClock.elapsedRealtime() < patience) continue;
                        end = End.SILENT;
                        return;
                    }
                    open = true;
                    link.main.post(() -> {
                        if (!stop) ear.open();
                    });
                }
                // speech is loud at the peaks only: the root spreads it over the bars
                level = (float) Math.sqrt(Math.min(1, peak / 16000f));
                link.sound(frame);
                bytes += frame.length;
                if (bytes + frame.length > WatchWire.TALK_MAX_BYTES) {
                    end = End.FULL;
                    return;
                }
                frame = new byte[WatchWire.AUDIO_FRAME]; // (the last one waits to be sent)
            }
            end = End.DONE;
        } catch (IllegalStateException | IllegalArgumentException | SecurityException e) {
            end = End.FAILED;
        } finally {
            if (mic != null) mic.release();
            level = 0;
            End why = end;
            int sent = bytes;
            link.main.post(() -> {
                if (!dropped) ear.over(why, sent);
            });
        }
    }

    /** Switches the sound chip on where there is one that has to be. Android's own microphone calls don't do it. */
    private boolean wake() {
        AudioManager a = link.c.getSystemService(AudioManager.class);
        String can = a.getParameters("dsp_recognizer_supported");
        if (can == null || !can.contains("yes")) return false;
        a.setParameters("dsp_set_pm_state=on");
        return true;
    }

    private static int peak(byte[] pcm) {
        int most = 0;
        for (int i = 0; i + 1 < pcm.length; i += 2) most = Math.max(most, Math.abs((short) (pcm[i] & 0xFF | pcm[i + 1] << 8)));
        return most;
    }
}
