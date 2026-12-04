package com.music.spectrum;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.media.audiofx.Visualizer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** 统一管理麦克风采集、本地播放列表和两种音源的频谱分析。 */
public final class AudioEngine {
    public static final int SPECTRUM_BINS = 128;
    private static final int SAMPLE_RATE = 44100;
    private static final int FFT_SIZE = 4096;
    private static final int HOP_SIZE = 1024;
    private static final float MIN_FREQUENCY = 35f;
    private static final float MAX_FREQUENCY = 16000f;
    /** 低频线性分柱截止频率：低于此频率用线性分柱，避免低频柱子过密。 */
    private static final float LOW_FREQ_LINEAR_LIMIT = 300f;
    /** 低频线性分柱数量：35Hz~300Hz 用 12 根柱子线性均分。 */
    private static final int LOW_FREQ_LINEAR_BANDS = 12;
    private static final float[] HANN_WINDOW = new float[FFT_SIZE];

    static {
        for (int i = 0; i < FFT_SIZE; i++) {
            HANN_WINDOW[i] = (float) (0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / (FFT_SIZE - 1)));
        }
    }

    public enum Mode {
        SINGLE,
        LOOP,
        SHUFFLE
    }

    public static final class Track {
        public final Uri uri;
        public final String name;

        public Track(Uri uri, String name) {
            this.uri = uri;
            this.name = name;
        }
    }

    public interface Listener {
        void onSpectrum(float[] spectrum);

        void onStateChanged();

        void onError(String message);
    }

    private final Context context;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Track> playlist = new ArrayList<>();
    private final Random random = new Random();

    private volatile boolean micRunning;
    private AudioRecord audioRecord;
    private Thread micThread;

    private MediaPlayer localPlayer;
    private Visualizer visualizer;
    private boolean localPrepared;
    private boolean playWhenPrepared;
    private int currentIndex = -1;
    private Mode mode = Mode.LOOP;

    // 系统音频捕获：拾取其他应用播放的音乐
    private Visualizer systemVisualizer;
    private volatile boolean systemRunning;

    public AudioEngine(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public boolean isMicRunning() {
        return micRunning;
    }

    public boolean hasLocal() {
        return !playlist.isEmpty();
    }

    public boolean isLocalReady() {
        return localPlayer != null && localPrepared;
    }

    public boolean isLocalPlaying() {
        MediaPlayer player = localPlayer;
        if (player == null || !localPrepared) {
            return false;
        }
        try {
            return player.isPlaying();
        } catch (IllegalStateException ignored) {
            return false;
        }
    }

    public List<Track> getPlaylist() {
        return Collections.unmodifiableList(playlist);
    }

    public int getCurrentIndex() {
        return currentIndex;
    }

    public int getCurrentPosition() {
        MediaPlayer player = localPlayer;
        if (player != null && localPrepared) {
            try {
                return player.getCurrentPosition();
            } catch (IllegalStateException ignored) {
            }
        }
        return 0;
    }

    public int getDuration() {
        MediaPlayer player = localPlayer;
        if (player != null && localPrepared) {
            try {
                return player.getDuration();
            } catch (IllegalStateException ignored) {
            }
        }
        return 0;
    }

    public void seekTo(int position) {
        MediaPlayer player = localPlayer;
        if (player != null && localPrepared) {
            try {
                player.seekTo(position);
            } catch (IllegalStateException ignored) {
            }
        }
    }

    public Mode getMode() {
        return mode;
    }

    public void setMode(Mode mode) {
        this.mode = mode == null ? Mode.LOOP : mode;
        notifyState();
    }

    public boolean isSystemRunning() {
        return systemRunning;
    }

    /** 启动系统音频捕获：拾取其他应用播放的音乐（Visualizer session 0）。 */
    public void startSystemAudio() {
        stopAllInternal();
        try {
            // Visualizer session 0 捕获系统全局音频输出
            Visualizer sysVis = new Visualizer(0);
            int maxCapture = Visualizer.getCaptureSizeRange()[1];
            sysVis.setCaptureSize(Math.min(1024, maxCapture));
            sysVis.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer source, byte[] waveform, int samplingRate) {
                }

                @Override
                public void onFftDataCapture(Visualizer source, byte[] fft, int samplingRate) {
                    if (systemRunning && source == systemVisualizer) {
                        listener.onSpectrum(mapLocalSpectrum(fft, samplingRate / 1000f));
                    }
                }
            }, Visualizer.getMaxCaptureRate(), false, true);
            systemVisualizer = sysVis;
            sysVis.setEnabled(true);
            systemRunning = true;
            notifyState();
        } catch (RuntimeException exception) {
            stopSystemAudio();
            notifyError("系统音频捕获不可用，请检查权限或设备支持");
        }
    }

    private void stopSystemAudio() {
        systemRunning = false;
        Visualizer sysVis = systemVisualizer;
        systemVisualizer = null;
        if (sysVis != null) {
            try {
                sysVis.setEnabled(false);
            } catch (IllegalStateException ignored) {
            }
            sysVis.release();
        }
    }

    public void startMicrophone() {
        stopAllInternal();
        int minimumBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
        );
        if (minimumBuffer <= 0) {
            notifyError("当前设备不支持麦克风音频采集");
            return;
        }

        try {
            AudioRecord record = new AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    Math.max(minimumBuffer * 2, FFT_SIZE * 2)
            );
            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                record.release();
                notifyError("麦克风初始化失败");
                return;
            }
            audioRecord = record;
            record.startRecording();
            micRunning = true;
            Thread thread = new Thread(() -> captureMicrophone(record), "MicSpectrum");
            micThread = thread;
            thread.start();
            notifyState();
        } catch (SecurityException exception) {
            stopMicrophone();
            notifyError("请允许应用使用麦克风");
        } catch (IllegalStateException exception) {
            stopMicrophone();
            notifyError("麦克风暂时不可用，请稍后重试");
        }
    }

    private void captureMicrophone(AudioRecord owner) {
        short[] window = new short[FFT_SIZE];
        short[] hop = new short[HOP_SIZE];
        float[] real = new float[FFT_SIZE];
        float[] imaginary = new float[FFT_SIZE];
        boolean unexpectedFailure = false;

        while (micRunning && owner == audioRecord) {
            int read;
            try {
                read = owner.read(hop, 0, HOP_SIZE);
            } catch (IllegalStateException exception) {
                break;
            }
            if (!micRunning || owner != audioRecord) {
                break;
            }
            if (read <= 0) {
                if (read < 0 && read != AudioRecord.ERROR_INVALID_OPERATION) {
                    unexpectedFailure = true;
                    break;
                }
                continue;
            }

            System.arraycopy(window, read, window, 0, FFT_SIZE - read);
            System.arraycopy(hop, 0, window, FFT_SIZE - read, read);
            for (int i = 0; i < FFT_SIZE; i++) {
                real[i] = window[i] * HANN_WINDOW[i] / 32768f;
                imaginary[i] = 0f;
            }
            Fft.transform(real, imaginary);
            listener.onSpectrum(mapMicrophoneSpectrum(real, imaginary));
        }

        if (unexpectedFailure && micRunning && owner == audioRecord) {
            mainHandler.post(() -> {
                if (micRunning && owner == audioRecord) {
                    stopMicrophone();
                    sendSilence();
                    notifyState();
                    notifyError("麦克风采集已中断");
                }
            });
        }
    }

    private float[] mapMicrophoneSpectrum(float[] real, float[] imaginary) {
        float[] output = new float[SPECTRUM_BINS];
        float maximumFrequency = Math.min(MAX_FREQUENCY, SAMPLE_RATE * 0.5f - 100f);
        int previousEnd = 0;
        for (int band = 0; band < SPECTRUM_BINS; band++) {
            float lowFrequency;
            float highFrequency;
            if (band < LOW_FREQ_LINEAR_BANDS) {
                // 低频线性分柱：35Hz~300Hz 均分，柱子覆盖更宽频率范围
                float step = (LOW_FREQ_LINEAR_LIMIT - MIN_FREQUENCY) / LOW_FREQ_LINEAR_BANDS;
                lowFrequency = MIN_FREQUENCY + step * band;
                highFrequency = MIN_FREQUENCY + step * (band + 1);
            } else {
                // 中高频对数分柱
                int logBand = band - LOW_FREQ_LINEAR_BANDS;
                int logBands = SPECTRUM_BINS - LOW_FREQ_LINEAR_BANDS;
                double startRatio = logBand / (double) logBands;
                double endRatio = (logBand + 1) / (double) logBands;
                lowFrequency = (float) (LOW_FREQ_LINEAR_LIMIT * Math.pow(maximumFrequency / LOW_FREQ_LINEAR_LIMIT, startRatio));
                highFrequency = (float) (LOW_FREQ_LINEAR_LIMIT * Math.pow(maximumFrequency / LOW_FREQ_LINEAR_LIMIT, endRatio));
            }
            int start = Math.max(1, (int) Math.floor(lowFrequency * FFT_SIZE / SAMPLE_RATE));
            int end = Math.min(FFT_SIZE / 2 - 1, (int) Math.ceil(highFrequency * FFT_SIZE / SAMPLE_RATE));
            // 确保相邻柱子的 bin 范围不重叠，避免多柱显示相同值
            start = Math.max(start, previousEnd + 1);
            if (start > end) {
                end = start;
            }
            if (end >= FFT_SIZE / 2) {
                break;
            }
            previousEnd = end;

            float normalizedPeak = 0f;
            for (int bin = start; bin <= end; bin++) {
                float magnitude = (float) Math.hypot(real[bin], imaginary[bin]);
                float amplitude = magnitude / (FFT_SIZE * 0.25f);
                float decibels = (float) (20.0 * Math.log10(amplitude + 0.0000001f));
                float normalized = (decibels + 72f) / 62f;
                normalizedPeak = Math.max(normalizedPeak, normalized);
            }
            output[band] = postProcess(normalizedPeak, band);
        }
        return output;
    }

    /** 后处理：低频衰减 → 底噪扣除 → 动态映射，避免弱信号形成固定高底柱。 */
    private static float postProcess(float raw, int band) {
        // 1. 低频额外增益衰减，压制天然过高能量
        float ratio = band / (float) SPECTRUM_BINS;
        if (ratio < 0.05f) {
            raw *= 0.35f;  // 前5%柱子：35Hz~48Hz，大幅衰减
        } else if (ratio < 0.1f) {
            raw *= 0.45f;  // 5%-10%：48Hz~66Hz
        } else if (ratio < 0.2f) {
            raw *= 0.6f;   // 10%-20%：66Hz~110Hz
        } else if (ratio < 0.35f) {
            raw *= 0.75f;  // 20%-35%：110Hz~200Hz
        }
        // 2. 先扣除底噪并重新占满动态范围，避免幂运算把微弱信号抬得过高
        raw = clamp(raw);
        if (raw <= 0.12f) {
            return 0f;
        }
        raw = (raw - 0.12f) / 0.88f;
        // 3. 适度提升有效弱信号，同时保留从底部向上的起伏空间
        raw = (float) Math.pow(raw, 0.65f);
        raw = raw * raw * (3f - 2f * raw);
        return raw < 0.04f ? 0f : clamp(raw);
    }

    /** 设置播放列表；current 为起始曲目，autoPlay 为 true 时立即播放。 */
    public void setPlaylist(List<Track> tracks, int startIndex, boolean autoPlay) {
        stopAllInternal();
        playlist.clear();
        if (tracks != null) {
            playlist.addAll(tracks);
        }
        if (playlist.isEmpty()) {
            currentIndex = -1;
            notifyState();
            return;
        }
        currentIndex = Math.max(0, Math.min(playlist.size() - 1, startIndex));
        if (autoPlay) {
            loadCurrent(true);
        } else {
            notifyState();
        }
    }

    public void playIndex(int index) {
        if (playlist.isEmpty()) {
            return;
        }
        stopMicrophone();
        currentIndex = Math.max(0, Math.min(playlist.size() - 1, index));
        releaseLocal();
        loadCurrent(true);
    }

    public void next() {
        advance(true);
    }

    public void previous() {
        advance(false);
    }

    private void advance(boolean forward) {
        if (playlist.isEmpty()) {
            return;
        }
        int size = playlist.size();
        int target;
        if (mode == Mode.SHUFFLE && size > 1) {
            target = randomOtherIndex();
        } else {
            target = (Math.max(0, currentIndex) + (forward ? 1 : size - 1)) % size;
        }
        playIndex(target);
    }

    private int randomOtherIndex() {
        int size = playlist.size();
        if (size <= 1) {
            return 0;
        }
        int target = currentIndex;
        while (target == currentIndex) {
            target = random.nextInt(size);
        }
        return target;
    }

    private void loadCurrent(boolean play) {
        if (currentIndex < 0 || currentIndex >= playlist.size()) {
            return;
        }
        Track track = playlist.get(currentIndex);
        MediaPlayer player = new MediaPlayer();
        localPlayer = player;
        localPrepared = false;
        playWhenPrepared = play;
        try {
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            player.setDataSource(context, track.uri);
            player.setOnPreparedListener(this::onLocalPrepared);
            player.setOnCompletionListener(this::onLocalCompleted);
            player.setOnErrorListener(this::onLocalError);
            player.prepareAsync();
            notifyState();
        } catch (IOException | SecurityException | IllegalStateException exception) {
            releaseLocal();
            notifyState();
            notifyError("无法读取音频：" + track.name);
        }
    }

    private void onLocalPrepared(MediaPlayer player) {
        if (player != localPlayer) {
            return;
        }
        localPrepared = true;
        try {
            createVisualizer(player);
            if (playWhenPrepared) {
                player.start();
            }
            notifyState();
        } catch (RuntimeException exception) {
            releaseLocal();
            sendSilence();
            notifyState();
            notifyError("当前设备无法分析这段音频");
        }
    }

    private void createVisualizer(MediaPlayer player) {
        releaseVisualizer();
        Visualizer owner = new Visualizer(player.getAudioSessionId());
        try {
            int maximumCaptureSize = Visualizer.getCaptureSizeRange()[1];
            owner.setCaptureSize(Math.min(1024, maximumCaptureSize));
            owner.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer source, byte[] waveform, int samplingRate) {
                    // 不需要波形数据。
                }

                @Override
                public void onFftDataCapture(Visualizer source, byte[] fft, int samplingRate) {
                    if (owner == visualizer && isLocalPlaying()) {
                        listener.onSpectrum(mapLocalSpectrum(fft, samplingRate / 1000f));
                    }
                }
            }, Visualizer.getMaxCaptureRate(), false, true);
            visualizer = owner;
            owner.setEnabled(true);
        } catch (RuntimeException exception) {
            if (visualizer == owner) {
                visualizer = null;
            }
            owner.release();
            throw exception;
        }
    }

    private float[] mapLocalSpectrum(byte[] fft, float samplingRate) {
        float[] output = new float[SPECTRUM_BINS];
        if (fft == null || fft.length < 4 || samplingRate <= 0f) {
            return output;
        }
        int captureSize = fft.length;
        int maximumBin = captureSize / 2 - 1;
        float maximumFrequency = Math.min(MAX_FREQUENCY, samplingRate * 0.5f - 100f);
        int previousEnd = 0;
        for (int band = 0; band < SPECTRUM_BINS; band++) {
            float lowFrequency;
            float highFrequency;
            if (band < LOW_FREQ_LINEAR_BANDS) {
                float step = (LOW_FREQ_LINEAR_LIMIT - MIN_FREQUENCY) / LOW_FREQ_LINEAR_BANDS;
                lowFrequency = MIN_FREQUENCY + step * band;
                highFrequency = MIN_FREQUENCY + step * (band + 1);
            } else {
                int logBand = band - LOW_FREQ_LINEAR_BANDS;
                int logBands = SPECTRUM_BINS - LOW_FREQ_LINEAR_BANDS;
                double startRatio = logBand / (double) logBands;
                double endRatio = (logBand + 1) / (double) logBands;
                lowFrequency = (float) (LOW_FREQ_LINEAR_LIMIT * Math.pow(maximumFrequency / LOW_FREQ_LINEAR_LIMIT, startRatio));
                highFrequency = (float) (LOW_FREQ_LINEAR_LIMIT * Math.pow(maximumFrequency / LOW_FREQ_LINEAR_LIMIT, endRatio));
            }
            int start = Math.max(1, (int) Math.floor(lowFrequency * captureSize / samplingRate));
            int end = Math.min(maximumBin, (int) Math.ceil(highFrequency * captureSize / samplingRate));
            start = Math.max(start, previousEnd + 1);
            if (start > end) {
                end = start;
            }
            if (start > maximumBin) {
                break;
            }
            end = Math.min(end, maximumBin);
            previousEnd = end;

            float peak = 0f;
            for (int bin = start; bin <= end; bin++) {
                int index = bin * 2;
                float real = fft[index];
                float imaginary = fft[index + 1];
                peak = Math.max(peak, (float) Math.hypot(real, imaginary));
            }
            float raw = (float) (Math.log1p(peak * 0.18f) / Math.log1p(32f));
            output[band] = postProcess(raw, band);
        }
        return output;
    }

    private void onLocalCompleted(MediaPlayer player) {
        if (player != localPlayer) {
            return;
        }
        if (playlist.isEmpty()) {
            return;
        }
        switch (mode) {
            case SINGLE:
                try {
                    player.seekTo(0);
                    if (visualizer != null) {
                        visualizer.setEnabled(true);
                    }
                    player.start();
                    notifyState();
                } catch (IllegalStateException exception) {
                    playIndex(currentIndex);
                }
                break;
            case SHUFFLE:
                playIndex(randomOtherIndex());
                break;
            case LOOP:
            default:
                playIndex((currentIndex + 1) % playlist.size());
                break;
        }
    }

    private boolean onLocalError(MediaPlayer player, int what, int extra) {
        if (player == localPlayer) {
            // 播放出错时自动跳到下一首，保证随机/循环播放不中断
            if (!playlist.isEmpty()) {
                if (mode == Mode.SHUFFLE) {
                    playIndex(randomOtherIndex());
                } else {
                    playIndex((currentIndex + 1) % playlist.size());
                }
            } else {
                releaseLocal();
                sendSilence();
                notifyState();
                notifyError("音频播放失败，请尝试其他文件");
            }
        }
        return true;
    }

    public void toggleLocal() {
        if (playlist.isEmpty()) {
            return;
        }
        MediaPlayer player = localPlayer;
        if (player == null || !localPrepared) {
            stopMicrophone();
            releaseLocal();
            loadCurrent(true);
            return;
        }
        try {
            if (player.isPlaying()) {
                pauseLocal();
            } else {
                if (player.getCurrentPosition() >= player.getDuration()) {
                    player.seekTo(0);
                }
                if (visualizer != null) {
                    visualizer.setEnabled(true);
                }
                player.start();
                notifyState();
            }
        } catch (IllegalStateException exception) {
            notifyError("播放器状态异常，请重新选择音乐");
        }
    }

    private void pauseLocal() {
        MediaPlayer player = localPlayer;
        if (player == null || !localPrepared) {
            return;
        }
        try {
            if (player.isPlaying()) {
                player.pause();
            }
        } catch (IllegalStateException ignored) {
            // 页面离开时会随即释放播放器。
        }
        disableVisualizer();
        sendSilence();
        notifyState();
    }

    public void stopAll() {
        stopAllInternal();
        sendSilence();
        notifyState();
    }

    private void stopAllInternal() {
        stopMicrophone();
        releaseLocal();
        stopSystemAudio();
    }

    private void stopMicrophone() {
        micRunning = false;
        AudioRecord record = audioRecord;
        audioRecord = null;
        micThread = null;
        if (record != null) {
            try {
                record.stop();
            } catch (IllegalStateException ignored) {
                // 已停止时无需再次处理。
            }
            record.release();
        }
    }

    private void releaseLocal() {
        releaseVisualizer();
        MediaPlayer player = localPlayer;
        localPlayer = null;
        localPrepared = false;
        if (player != null) {
            try {
                player.stop();
            } catch (IllegalStateException ignored) {
                // 尚未进入可停止状态时直接释放即可。
            }
            player.reset();
            player.release();
        }
    }

    private void disableVisualizer() {
        if (visualizer != null) {
            try {
                visualizer.setEnabled(false);
            } catch (IllegalStateException ignored) {
                // 已释放的分析器无需再次停用。
            }
        }
    }

    private void releaseVisualizer() {
        Visualizer current = visualizer;
        visualizer = null;
        if (current != null) {
            try {
                current.setEnabled(false);
            } catch (IllegalStateException ignored) {
                // 允许重复释放。
            }
            current.release();
        }
    }

    private void sendSilence() {
        listener.onSpectrum(new float[SPECTRUM_BINS]);
    }

    private void notifyState() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listener.onStateChanged();
        } else {
            mainHandler.post(listener::onStateChanged);
        }
    }

    private void notifyError(String message) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listener.onError(message);
        } else {
            mainHandler.post(() -> listener.onError(message));
        }
    }

    private static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
